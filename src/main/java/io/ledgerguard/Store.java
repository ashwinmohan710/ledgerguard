package io.ledgerguard;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The ledger in PostgreSQL. A transfer's id is its idempotency key. */
public final class Store implements AutoCloseable {
  private final Connection db;

  public Store(String url) throws SQLException {
    db = DriverManager.getConnection(url);
  }

  public void createSchema() throws SQLException {
    try (Statement s = db.createStatement()) {
      s.execute("""
          create table if not exists transfer (id bigint primary key, line text not null);
          create table if not exists entry (transfer_id bigint references transfer, account text, currency text, amount numeric);
          create table if not exists balance (account text, currency text, amount numeric not null, primary key (account, currency));
          create table if not exists counter (name text primary key, value bigint not null);
          create table if not exists finding (key text primary key, kind text, transfers bigint[], found_at timestamptz default now());
          """);
    }
  }

  public void reset() throws SQLException {
    try (Statement s = db.createStatement()) {
      s.execute("truncate transfer, entry, balance, counter, finding");
    }
  }

  /** Apply each transfer at most once, all or nothing. Returns how many were repeats. */
  public int apply(List<Transfer> batch) throws SQLException {
    db.setAutoCommit(false);
    try {
      List<Transfer> fresh = new ArrayList<>();
      try (PreparedStatement insert = db.prepareStatement("insert into transfer values (?, ?) on conflict do nothing")) {
        for (Transfer t : batch.stream().sorted((a, b) -> Long.compare(a.id(), b.id())).toList()) {
          insert.setLong(1, t.id());
          insert.setString(2, t.line());
          if (insert.executeUpdate() == 1) fresh.add(t);
        }
      }
      try (PreparedStatement entry = db.prepareStatement("insert into entry values (?, ?, ?, ?)")) {
        for (Transfer t : fresh) {
          for (var change : Books.changes(List.of(t)).entrySet()) {
            entry.setLong(1, t.id());
            entry.setString(2, change.getKey().account());
            entry.setString(3, change.getKey().currency());
            entry.setBigDecimal(4, change.getValue());
            entry.addBatch();
          }
        }
        entry.executeBatch();
      }
      try (PreparedStatement balance = db.prepareStatement("insert into balance values (?, ?, ?) "
          + "on conflict (account, currency) do update set amount = balance.amount + excluded.amount")) {
        for (var change : Books.changes(fresh).entrySet()) {
          balance.setString(1, change.getKey().account());
          balance.setString(2, change.getKey().currency());
          balance.setBigDecimal(3, change.getValue());
          balance.addBatch();
        }
        balance.executeBatch();
      }
      count("applied", fresh.size());
      count("repeats", batch.size() - fresh.size());
      db.commit();
      return batch.size() - fresh.size();
    } catch (SQLException e) {
      db.rollback();
      throw e;
    } finally {
      db.setAutoCommit(true);
    }
  }

  public void count(String name, long by) throws SQLException {
    try (PreparedStatement s = db.prepareStatement("insert into counter values (?, ?) "
        + "on conflict (name) do update set value = counter.value + excluded.value")) {
      s.setString(1, name);
      s.setLong(2, by);
      s.executeUpdate();
    }
  }

  public Map<String, Long> counters() throws SQLException {
    Map<String, Long> out = new LinkedHashMap<>();
    try (var rows = db.createStatement().executeQuery("select name, value from counter")) {
      while (rows.next()) out.put(rows.getString(1), rows.getLong(2));
    }
    return out;
  }

  public void record(Detector.Finding finding) throws SQLException {
    try (PreparedStatement s = db.prepareStatement("insert into finding (key, kind, transfers) values (?, ?, ?) "
        + "on conflict (key) do update set transfers = excluded.transfers "
        + "where cardinality(excluded.transfers) > cardinality(finding.transfers)")) {
      s.setString(1, finding.key());
      s.setString(2, finding.kind());
      s.setArray(3, db.createArrayOf("bigint", finding.edges().stream().map(Detector.Edge::id).toArray()));
      s.executeUpdate();
    }
  }

  public record Stored(String key, String kind, List<Long> transfers) {}

  public List<Stored> findings() throws SQLException {
    List<Stored> out = new ArrayList<>();
    try (var rows = db.createStatement().executeQuery("select key, kind, transfers from finding order by found_at, key")) {
      while (rows.next()) {
        out.add(new Stored(rows.getString(1), rows.getString(2), List.of((Long[]) rows.getArray(3).getArray())));
      }
    }
    return out;
  }

  public Map<Books.Key, BigDecimal> balances() throws SQLException {
    Map<Books.Key, BigDecimal> out = new java.util.TreeMap<>();
    try (var rows = db.createStatement().executeQuery("select account, currency, amount from balance")) {
      while (rows.next()) out.put(new Books.Key(rows.getString(1), rows.getString(2)), rows.getBigDecimal(3));
    }
    return out;
  }

  @Override
  public void close() throws SQLException {
    db.close();
  }
}
