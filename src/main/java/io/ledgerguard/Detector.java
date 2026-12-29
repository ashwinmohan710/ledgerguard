package io.ledgerguard;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Three rules over the flow of money. Results do not depend on the order transfers arrive in. */
public final class Detector {
  static final long FAN_WINDOW = 3 * 24 * 60;
  static final int FAN_SIZE = 6;
  static final long CYCLE_WINDOW = 5 * 24 * 60;
  static final int MAX_HOPS = 12;
  private static final int SEARCH_LIMIT = 4000;

  public record Edge(long id, String from, String to, long minute) {}

  public record Finding(String kind, String key, List<Edge> edges) {}

  /** Where past transfers are looked up. Redis in the service, a map in tests. */
  public interface Graph {
    List<Edge> out(String account, long from, long to);

    List<Edge> in(String account, long from, long to);
  }

  private final Graph graph;

  public Detector(Graph graph) {
    this.graph = graph;
  }

  /** What this transfer, already added to the graph, completes. */
  public List<Finding> inspect(Edge edge) {
    List<Finding> found = new ArrayList<>();
    if (edge.from().equals(edge.to())) return found;
    fan("fan-out", edge.from(), edge.minute(), true, found);
    fan("fan-in", edge.to(), edge.minute(), false, found);
    List<Edge> loop = cycle(edge);
    if (loop != null) {
      var accounts = loop.stream().map(Edge::from).sorted().toList();
      found.add(new Finding("cycle", "cycle:" + String.join("|", accounts), loop));
    }
    return found;
  }

  private void fan(String kind, String hub, long minute, boolean outward, List<Finding> found) {
    // Fixed windows, so every worker names the same case the same way.
    long bucket = Math.floorDiv(minute, FAN_WINDOW);
    long start = bucket * FAN_WINDOW;
    List<Edge> edges = outward ? graph.out(hub, start, start + FAN_WINDOW - 1) : graph.in(hub, start, start + FAN_WINDOW - 1);
    Map<String, Edge> others = new LinkedHashMap<>();
    for (Edge e : edges) {
      String other = outward ? e.to() : e.from();
      if (!other.equals(hub)) others.putIfAbsent(other, e);
    }
    if (others.size() >= FAN_SIZE) {
      found.add(new Finding(kind, kind + ":" + hub + ":" + bucket, List.copyOf(others.values())));
    }
  }

  /**
   * A loop back to the sender in which money could have moved hop by hop: going round the loop from
   * the right starting point, the times never go backwards.
   */
  List<Edge> cycle(Edge first) {
    List<Edge> path = new ArrayList<>(List.of(first));
    Set<String> seen = new HashSet<>(List.of(first.to()));
    int[] budget = {SEARCH_LIMIT};
    return walk(first, first, false, path, seen, budget) ? path : null;
  }

  private boolean walk(Edge first, Edge last, boolean wrapped, List<Edge> path, Set<String> seen, int[] budget) {
    for (Edge next : graph.out(last.to(), first.minute() - CYCLE_WINDOW, first.minute() + CYCLE_WINDOW)) {
      if (budget[0]-- <= 0) return false;
      boolean nowWrapped = wrapped;
      if (next.minute() < last.minute()) {
        // The one allowed step back in time: the loop's earliest hop.
        if (wrapped || next.minute() >= first.minute()) continue;
        nowWrapped = true;
      } else if (wrapped && next.minute() > first.minute()) {
        continue;
      }
      if (next.to().equals(first.from())) {
        if (path.size() < 2) continue;
        path.add(next);
        return true;
      }
      if (path.size() + 1 >= MAX_HOPS || !seen.add(next.to())) continue;
      path.add(next);
      if (walk(first, next, nowWrapped, path, seen, budget)) return true;
      path.remove(path.size() - 1);
      seen.remove(next.to());
    }
    return false;
  }
}
