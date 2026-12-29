package io.ledgerguard;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.StringSerializer;

/** Publishes transfers to Kafka and keeps two worker processes consuming them. */
public final class Pipeline implements AutoCloseable {
  private static final int WORKERS = 2;
  private final Config config;
  private final KafkaProducer<String, String> producer;
  private final List<Process> workers = new ArrayList<>();
  private volatile int killed;

  public Pipeline(Config config) throws Exception {
    this.config = config;
    var settings = new Properties();
    settings.put("bootstrap.servers", config.kafka());
    try (var admin = Admin.create(settings)) {
      admin.createTopics(List.of(new NewTopic(Worker.TOPIC, 4, (short) 1))).all().get();
    } catch (ExecutionException e) {
      if (!(e.getCause() instanceof TopicExistsException)) throw e;
    }
    producer = new KafkaProducer<>(settings, new StringSerializer(), new StringSerializer());
  }

  /** Keyed by sender, so one account's transfers stay in order on one partition. */
  public void publish(List<Transfer> transfers) {
    for (Transfer t : transfers) producer.send(new ProducerRecord<>(Worker.TOPIC, t.from(), t.line()));
    producer.flush();
  }

  public synchronized void startWorkers() throws Exception {
    workers.removeIf(p -> !p.isAlive());
    while (workers.size() < WORKERS) {
      var java = System.getProperty("java.home") + "/bin/java";
      var builder = new ProcessBuilder(java, "-Xmx192m", "-cp", System.getProperty("java.class.path"),
          Main.class.getName(), "worker").inheritIO();
      builder.environment().putAll(Map.of("KAFKA", config.kafka(), "DATABASE_URL", config.database(),
          "REDIS", config.redisHost() + ":" + config.redisPort()));
      workers.add(builder.start());
    }
  }

  /** SIGKILL one worker: no shutdown hooks, no last commit. */
  public synchronized long kill() throws Exception {
    Process victim = workers.stream().filter(Process::isAlive).findFirst().orElseThrow();
    long pid = victim.pid();
    victim.destroyForcibly().waitFor();
    killed++;
    return pid;
  }

  public synchronized long alive() {
    return workers.stream().filter(Process::isAlive).count();
  }

  public int killed() {
    return killed;
  }

  @Override
  public synchronized void close() {
    producer.close();
    workers.forEach(Process::destroy);
  }
}
