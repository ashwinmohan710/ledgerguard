package io.ledgerguard;

public record Config(String kafka, String database, String redisHost, int redisPort, int port, String data) {
  public static Config fromEnv() {
    String[] redis = env("REDIS", "localhost:6379").split(":");
    return new Config(env("KAFKA", "localhost:9092"),
        env("DATABASE_URL", "jdbc:postgresql://localhost:5432/postgres?user=postgres&password=local-demo"),
        redis[0], Integer.parseInt(redis[1]), Integer.parseInt(env("PORT", "8080")), env("DATA", "data/transfers.csv"));
  }

  private static String env(String name, String fallback) {
    return System.getenv().getOrDefault(name, fallback);
  }
}
