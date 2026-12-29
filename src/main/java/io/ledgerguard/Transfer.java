package io.ledgerguard;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** One line of the slice. The laundering labels are only used to score the detectors. */
public record Transfer(long id, long minute, String from, String to, BigDecimal paid, String paidCurrency,
    BigDecimal received, String receivedCurrency, String format, int attempt, String pattern) {

  public static Transfer parse(String line) {
    String[] f = line.split(",", -1);
    long minute = LocalDateTime.parse(f[1]).toEpochSecond(ZoneOffset.UTC) / 60;
    return new Transfer(Long.parseLong(f[0]), minute, f[2], f[3], new BigDecimal(f[4]), f[5],
        new BigDecimal(f[6]), f[7], f[8], Integer.parseInt(f[9]), f[10]);
  }

  public String line() {
    String time = LocalDateTime.ofEpochSecond(minute * 60, 0, ZoneOffset.UTC).toString();
    return String.join(",", Long.toString(id), time, from, to, paid.toPlainString(), paidCurrency,
        received.toPlainString(), receivedCurrency, format, Integer.toString(attempt), pattern);
  }

  public static List<Transfer> load(Path file) throws IOException {
    try (var lines = Files.lines(file)) {
      return lines.skip(1).map(Transfer::parse).toList();
    }
  }
}
