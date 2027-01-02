import ai.chronos.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/** Independent local report, with an application-specific policy for recurring full-day queries. */
public class Embedded {
  static final class Daily implements Function<Session.Observation, Engine.Policy> {
    private int daily;

    public Engine.Policy apply(Session.Observation o) {
      daily = o.trace().requested() == 24 ? daily + 1 : 0;
      return daily >= 3 ? Engine.Policy.EXACT : Engine.Policy.LRU;
    }
  }

  public static void main(String[] args) {
    Source source =
        (query, from, to) -> {
          var buckets = new ArrayList<Source.Bucket>();
          for (long h = from; h < to; h++) buckets.add(new Source.Bucket(1, h, h, h));
          return buckets;
        };
    var session = new Session(source, 480 * 48, new Daily());
    var date = Instant.parse("2026-01-01T00:00:00Z");
    var request = new Query(date, date.plusSeconds(86400), Query.Op.SUM, Map.of());
    for (int i = 0; i < 5; i++) {
      var result = session.query(request);
      if (result.rows().stream().mapToLong(Source.Bucket::sum).sum() != 276)
        throw new AssertionError();
      System.out.println("report " + i + " source reads " + result.metrics().calls());
    }
    if (session.switches() != 1 || session.stats().full() != 1) throw new AssertionError();
  }
}
