package ai.chronos;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

public record Query(Instant start, Instant end, Op op, Map<String, String> filters) {
  public enum Op {
    COUNT,
    SUM,
    MIN,
    MAX,
    AVG
  }

  static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");
  static final Map<String, Set<String>> OPTIONS =
      Map.of(
          "region", Set.of("east", "west", "north", "south"),
          "category", Set.of("books", "tech", "food"),
          "segment", Set.of("business", "consumer"),
          "event", Set.of("sale", "return"));

  public Query {
    if (start == null
        || end == null
        || op == null
        || start.isBefore(BASE)
        || end.isAfter(BASE.plusSeconds(744 * 3600))
        || !start.isBefore(end)
        || !aligned(start)
        || !aligned(end)) throw new IllegalArgumentException();
    if (filters == null) filters = Map.of();
    filters.forEach(
        (k, v) -> {
          if (v == null || !OPTIONS.getOrDefault(k, Set.of()).contains(v))
            throw new IllegalArgumentException();
        });
    filters = Collections.unmodifiableMap(new TreeMap<>(filters));
  }

  static boolean aligned(Instant t) {
    return t.getNano() == 0 && t.getEpochSecond() % 3600 == 0;
  }

  int first() {
    return (int) ((start.getEpochSecond() - BASE.getEpochSecond()) / 3600);
  }

  int length() {
    return (int) ((end.getEpochSecond() - start.getEpochSecond()) / 3600);
  }

  String identity() {
    return "sales.v1/cents/hour/asc/" + op + "/" + filters;
  }

  String hash() {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(identity().getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
