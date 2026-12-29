package io.ledgerguard;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Turns findings into the case queue and scores them against the dataset's labels. */
public final class Cases {
  private final Map<Long, Transfer> byId = new HashMap<>();
  private final int attempts;

  public Cases(List<Transfer> transfers) {
    transfers.forEach(t -> byId.put(t.id(), t));
    attempts = (int) transfers.stream().mapToInt(Transfer::attempt).filter(a -> a > 0).distinct().count();
  }

  public List<Map<String, Object>> queue(List<Store.Stored> findings) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (var finding : findings) {
      var transfers = finding.transfers().stream().map(byId::get).sorted(Comparator.comparingLong(Transfer::minute)).toList();
      long labelled = transfers.stream().filter(t -> t.attempt() > 0).count();
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("key", finding.key());
      item.put("kind", finding.kind());
      item.put("laundering", labelled * 2 > transfers.size());
      item.put("labelled", labelled);
      item.put("transfers", transfers.stream().map(t -> Map.of("id", t.id(), "from", t.from(), "to", t.to(),
          "amount", t.paid(), "currency", t.paidCurrency(), "minute", t.minute(), "label", t.pattern())).toList());
      out.add(item);
    }
    out.sort(Comparator.<Map<String, Object>, Integer>comparing(c -> List.of("cycle", "fan-out", "fan-in").indexOf(c.get("kind")))
        .thenComparing(c -> -((List<?>) c.get("transfers")).size()));
    return out;
  }

  /** How many flagged cases are really laundering, and how many labelled attempts any case touched. */
  public Map<String, Object> score(List<Store.Stored> findings) {
    var caught = new HashSet<Integer>();
    int right = 0;
    for (var finding : findings) {
      var transfers = finding.transfers().stream().map(byId::get).toList();
      if (transfers.stream().filter(t -> t.attempt() > 0).count() * 2 > transfers.size()) {
        right++;
        transfers.stream().filter(t -> t.attempt() > 0).forEach(t -> caught.add(t.attempt()));
      }
    }
    return Map.of("cases", findings.size(), "right", right, "attempts", attempts, "caught", caught.size());
  }

  /** Work the balances out again from the source file and compare them with the ledger. */
  public static Map<String, Object> audit(List<Transfer> published, Map<Books.Key, BigDecimal> ledger) {
    var expected = Books.changes(published);
    long wrong = expected.entrySet().stream()
        .filter(e -> ledger.getOrDefault(e.getKey(), BigDecimal.ZERO).compareTo(e.getValue()) != 0).count();
    long extra = ledger.entrySet().stream()
        .filter(e -> !expected.containsKey(e.getKey()) && e.getValue().signum() != 0).count();
    return Map.of("accounts", expected.size(), "wrong", wrong + extra, "match", wrong + extra == 0);
  }
}
