package io.ledgerguard;

import java.util.List;
import redis.clients.jedis.JedisPooled;

/** Who paid whom and when, as sorted sets. Adding the same transfer twice changes nothing. */
public final class RedisGraph implements Detector.Graph {
  private final JedisPooled redis;

  public RedisGraph(JedisPooled redis) {
    this.redis = redis;
  }

  public Detector.Edge add(Transfer t) {
    var edge = new Detector.Edge(t.id(), t.from(), t.to(), t.minute());
    if (!t.from().equals(t.to())) {
      redis.zadd("out:" + t.from(), t.minute(), t.id() + "|" + t.to());
      redis.zadd("in:" + t.to(), t.minute(), t.id() + "|" + t.from());
    }
    return edge;
  }

  public List<Detector.Edge> out(String account, long from, long to) {
    return redis.zrangeByScoreWithScores("out:" + account, from, to).stream().map(z -> {
      String[] part = z.getElement().split("\\|");
      return new Detector.Edge(Long.parseLong(part[0]), account, part[1], (long) z.getScore());
    }).toList();
  }

  public List<Detector.Edge> in(String account, long from, long to) {
    return redis.zrangeByScoreWithScores("in:" + account, from, to).stream().map(z -> {
      String[] part = z.getElement().split("\\|");
      return new Detector.Edge(Long.parseLong(part[0]), part[1], account, (long) z.getScore());
    }).toList();
  }
}
