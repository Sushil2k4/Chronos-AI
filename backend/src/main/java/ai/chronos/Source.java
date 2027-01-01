package ai.chronos;

import java.math.*;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

public interface Source {
  record Bucket(long count, long sum, Long min, Long max) {
    static final Bucket EMPTY = new Bucket(0, 0, null, null);

    public BigDecimal value(Query.Op op) {
      if (count == 0 && op != Query.Op.COUNT) return null;
      return switch (op) {
        case COUNT -> BigDecimal.valueOf(count);
        case SUM -> BigDecimal.valueOf(sum);
        case MIN -> BigDecimal.valueOf(min);
        case MAX -> BigDecimal.valueOf(max);
        case AVG ->
            BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(count), 6, RoundingMode.HALF_UP);
      };
    }
  }

  List<Bucket> fetch(Query q, int from, int to);

  static Source postgres(JdbcTemplate db) {
    return (q, from, to) -> {
      var rows = new ArrayList<>(Collections.nCopies(to - from, Bucket.EMPTY));
      var sql =
          new StringBuilder(
              "select floor(extract(epoch from (ts - ?::timestamptz))/3600)::int,"
                  + " count(*),sum(cents),min(cents),max(cents) from sales where ts>=? and ts<?");
      var base = Timestamp.from(Query.BASE.plusSeconds(from * 3600L));
      List<Object> params =
          new ArrayList<>(List.of(base, base, Timestamp.from(Query.BASE.plusSeconds(to * 3600L))));
      q.filters()
          .forEach(
              (name, value) -> {
                // Identifiers can only come from the closed Query allowlist.
                sql.append(" and ").append(name).append("=?");
                params.add(value);
              });
      db.query(
          sql + " group by 1",
          rs -> {
            rows.set(
                rs.getInt(1),
                new Bucket(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)));
          },
          params.toArray());
      return rows;
    };
  }
}
