package io.ledgerguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import redis.clients.jedis.JedisPooled;

/** The web server, the supervisor of the workers and the demo controls. */
public final class Main {
  private static final ObjectMapper JSON = new ObjectMapper();

  public static void main(String[] args) throws Exception {
    Config config = Config.fromEnv();
    if (args.length > 0 && args[0].equals("worker")) {
      Worker.run(config);
      return;
    }
    new Main(config).serve();
  }

  private final Config config;
  private final List<Transfer> transfers;
  private final Cases cases;
  private final Store store;
  private final JedisPooled redis;
  private final Pipeline pipeline;
  private final AtomicBoolean busy = new AtomicBoolean();
  private volatile long published;
  private volatile String step = "idle";

  private Main(Config config) throws Exception {
    this.config = config;
    transfers = Transfer.load(Path.of(config.data()));
    cases = new Cases(transfers);
    store = connect(config);
    store.createSchema();
    redis = new JedisPooled(config.redisHost(), config.redisPort());
    pipeline = new Pipeline(config);
    Runtime.getRuntime().addShutdownHook(new Thread(pipeline::close));
    pipeline.startWorkers();
    published = store.counters().isEmpty() ? 0 : transfers.size();
  }

  private static Store connect(Config config) throws Exception {
    for (int attempt = 0;; attempt++) {
      try {
        return new Store(config.database());
      } catch (java.sql.SQLException e) {
        if (attempt > 30) throw e;
        Thread.sleep(1000);
      }
    }
  }

  private void serve() throws IOException {
    var server = HttpServer.create(new InetSocketAddress(config.port()), 0);
    server.setExecutor(Executors.newFixedThreadPool(4));
    server.createContext("/", this::handle);
    server.start();
    System.out.println("LedgerGuard on http://localhost:" + config.port());
  }

  private void handle(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    boolean post = exchange.getRequestMethod().equals("POST");
    try {
      if (path.equals("/api/state")) send(exchange, 200, state());
      else if (path.equals("/api/cases")) send(exchange, 200, cases.queue(store()));
      else if (post && path.equals("/api/run")) send(exchange, start(false) ? 202 : 409, Map.of("step", step));
      else if (post && path.equals("/api/chaos")) send(exchange, start(true) ? 202 : 409, Map.of("step", step));
      else file(exchange, path);
    } catch (Exception e) {
      e.printStackTrace();
      send(exchange, 500, Map.of("error", "something went wrong on the server"));
    } finally {
      exchange.close();
    }
  }

  private List<Store.Stored> store() throws Exception {
    synchronized (store) {
      return store.findings();
    }
  }

  private Map<String, Object> state() throws Exception {
    synchronized (store) {
      var counters = store.counters();
      var findings = store.findings();
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("total", transfers.size());
      out.put("published", published);
      out.put("applied", counters.getOrDefault("applied", 0L));
      out.put("repeats", counters.getOrDefault("repeats", 0L));
      out.put("workers", pipeline.alive());
      out.put("killed", pipeline.killed());
      out.put("step", step);
      out.put("busy", busy.get());
      out.put("score", cases.score(findings));
      out.put("audit", Cases.audit(transfers, store.balances()));
      return out;
    }
  }

  private boolean start(boolean chaos) {
    if (!busy.compareAndSet(false, true)) return false;
    new Thread(() -> {
      try {
        if (chaos) chaos();
        else feed();
      } catch (Exception e) {
        e.printStackTrace();
        step = "failed";
      } finally {
        busy.set(false);
      }
    }).start();
    return true;
  }

  /** Start over with an empty ledger and send every transfer once. */
  private void feed() throws Exception {
    step = "sending";
    synchronized (store) {
      store.reset();
    }
    redis.flushDB();
    pipeline.startWorkers();
    published = 0;
    for (int i = 0; i < transfers.size(); i += 500) {
      var slice = transfers.subList(i, Math.min(i + 500, transfers.size()));
      pipeline.publish(slice);
      published += slice.size();
    }
    settle(transfers.size(), 0);
    step = "idle";
  }

  /** Send everything a second time, kill a worker while it is busy, then bring a new one up. */
  private void chaos() throws Exception {
    step = "sending everything again";
    long before = seen();
    pipeline.publish(transfers);
    pipeline.publish(transfers.subList(0, transfers.size() / 2));
    await(before + transfers.size() / 4);
    long pid = pipeline.kill();
    step = "killed worker " + pid;
    Thread.sleep(3000);
    pipeline.startWorkers();
    step = "new worker catching up";
    settle(before + transfers.size() + transfers.size() / 2, 0);
    step = "idle";
  }

  private long seen() throws Exception {
    synchronized (store) {
      var counters = store.counters();
      return counters.getOrDefault("applied", 0L) + counters.getOrDefault("repeats", 0L);
    }
  }

  private void await(long target) throws Exception {
    for (int i = 0; i < 600 && seen() < target; i++) Thread.sleep(100);
  }

  /** Wait until the workers have handled at least this many deliveries and gone quiet. */
  private void settle(long target, long quiet) throws Exception {
    await(target);
    long last = -1;
    for (int i = 0; i < 120; i++) {
      long now = seen();
      if (now == last && now >= target) return;
      last = now;
      Thread.sleep(1500);
    }
  }

  private void file(HttpExchange exchange, String path) throws IOException {
    String name = path.equals("/") ? "index.html" : path.substring(1);
    if (!List.of("index.html", "app.js", "style.css").contains(name)) {
      send(exchange, 404, Map.of("error", "not found"));
      return;
    }
    try (var in = Main.class.getResourceAsStream("/web/" + name)) {
      byte[] body = in.readAllBytes();
      String type = name.endsWith("js") ? "text/javascript" : name.endsWith("css") ? "text/css" : "text/html";
      exchange.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
    }
  }

  private void send(HttpExchange exchange, int status, Object value) throws IOException {
    byte[] body = JSON.writeValueAsBytes(value);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, body.length);
    exchange.getResponseBody().write(body);
  }
}
