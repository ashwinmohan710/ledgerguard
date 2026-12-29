package io.ledgerguard;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Double entry. Every transfer adds up to zero in each currency. */
public final class Books {
  /** Holds the other side of a currency conversion. */
  public static final String EXCHANGE = "EXCHANGE";

  public record Key(String account, String currency) implements Comparable<Key> {
    public int compareTo(Key other) {
      int byAccount = account.compareTo(other.account);
      return byAccount != 0 ? byAccount : currency.compareTo(other.currency);
    }
  }

  private Books() {}

  /** Balance changes for a set of transfers, in a fixed order so concurrent writers cannot deadlock. */
  public static Map<Key, BigDecimal> changes(List<Transfer> transfers) {
    Map<Key, BigDecimal> out = new TreeMap<>();
    for (Transfer t : transfers) {
      add(out, t.from(), t.paidCurrency(), t.paid().negate());
      add(out, t.to(), t.receivedCurrency(), t.received());
      if (!t.paidCurrency().equals(t.receivedCurrency()) || t.paid().compareTo(t.received()) != 0) {
        add(out, EXCHANGE, t.paidCurrency(), t.paid());
        add(out, EXCHANGE, t.receivedCurrency(), t.received().negate());
      }
    }
    return out;
  }

  private static void add(Map<Key, BigDecimal> into, String account, String currency, BigDecimal amount) {
    into.merge(new Key(account, currency), amount, BigDecimal::add);
  }
}
