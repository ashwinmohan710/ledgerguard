package io.ledgerguard;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import redis.clients.jedis.JedisPooled;

/**
 * One consumer process. It commits to the database first and tells Kafka afterwards, so a worker
 * killed in between gets the same transfers again. The ledger ignores the repeats.
 */
public final class Worker {
  static final String TOPIC = "transfers";

  static void run(Config config) throws Exception {
    var settings = new Properties();
    settings.put("bootstrap.servers", config.kafka());
    settings.put("group.id", "ledger");
    settings.put("enable.auto.commit", "false");
    settings.put("auto.offset.reset", "earliest");
    settings.put("max.poll.records", "250");
    settings.put("session.timeout.ms", "6000");
    settings.put("heartbeat.interval.ms", "1500");
    try (var store = new Store(config.database());
        var redis = new JedisPooled(config.redisHost(), config.redisPort());
        var consumer = new KafkaConsumer<>(settings, new StringDeserializer(), new StringDeserializer())) {
      var graph = new RedisGraph(redis);
      var detector = new Detector(graph);
      consumer.subscribe(List.of(TOPIC));
      while (true) {
        var records = consumer.poll(Duration.ofMillis(200));
        if (records.isEmpty()) continue;
        List<Transfer> batch = new ArrayList<>();
        records.forEach(r -> batch.add(Transfer.parse(r.value())));
        store.apply(batch);
        // Repeats are inspected too: a crash may have struck after the ledger commit and before this.
        for (Transfer t : batch) {
          for (var finding : detector.inspect(graph.add(t))) store.record(finding);
        }
        Thread.sleep(60); // paces the demo so a kill lands mid-stream
        consumer.commitSync();
      }
    }
  }
}
