package io.ledgerguard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class LedgerTest {
  private final List<Detector.Edge> edges = new ArrayList<>();
  private final Detector detector = new Detector(new Detector.Graph() {
    public List<Detector.Edge> out(String a, long from, long to) {
      return edges.stream().filter(e -> e.from().equals(a) && e.minute() >= from && e.minute() <= to).toList();
    }

    public List<Detector.Edge> in(String a, long from, long to) {
      return edges.stream().filter(e -> e.to().equals(a) && e.minute() >= from && e.minute() <= to).toList();
    }
  });

  private Detector.Edge add(long id, String from, String to, long minute) {
    var edge = new Detector.Edge(id, from, to, minute);
    edges.add(edge);
    return edge;
  }

  @Test
  void everyCurrencyAddsUpToZero() throws Exception {
    var changes = Books.changes(Transfer.load(Path.of("data/transfers.csv")));
    var totals = changes.entrySet().stream().collect(Collectors.groupingBy(e -> e.getKey().currency(),
        Collectors.reducing(BigDecimal.ZERO, e -> e.getValue(), BigDecimal::add)));
    totals.values().forEach(total -> assertEquals(0, total.signum()));
  }

  @Test
  void aLoopIsFoundWhicheverHopArrivesLast() {
    add(2, "B", "C", 20);
    add(3, "C", "A", 30);
    var first = add(1, "A", "B", 10);
    assertEquals("cycle:A|B|C", detector.inspect(first).get(0).key());
    assertEquals("cycle:A|B|C", detector.inspect(edges.get(0)).get(0).key());
    assertEquals("cycle:A|B|C", detector.inspect(edges.get(1)).get(0).key());
  }

  @Test
  void moneyCannotGoBackInTime() {
    add(1, "A", "B", 30);
    add(2, "B", "C", 20);
    var last = add(3, "C", "A", 10);
    assertNull(detector.cycle(last));
  }

  @Test
  void sixDifferentRecipientsMakeAFanOut() {
    Detector.Edge edge = null;
    for (int i = 0; i < 5; i++) edge = add(i, "hub", "r" + i, i);
    assertEquals(List.of(), detector.inspect(edge));
    edge = add(9, "hub", "r9", 9);
    assertEquals("fan-out", detector.inspect(edge).get(0).kind());
  }

  @Test
  void aTransferSurvivesTheTripThroughKafka() {
    var line = "7,2022-09-01T00:20,1-A,2-B,3697.34,Euro,4000.00,US Dollar,ACH,3,CYCLE";
    assertEquals(line, Transfer.parse(line).line());
  }
}
