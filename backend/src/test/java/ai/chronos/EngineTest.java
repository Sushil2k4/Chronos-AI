package ai.chronos;

import static org.junit.jupiter.api.Assertions.*;

import ai.chronos.Engine.*;
import ai.chronos.Source.Bucket;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;

class EngineTest {
  static Query q(int i, int n) {
    return new Query(
        Query.BASE.plusSeconds(i * 3600L),
        Query.BASE.plusSeconds((i + n) * 3600L),
        Query.Op.SUM,
        Map.of());
  }

  Source empty = (q, a, b) -> Collections.nCopies(b - a, Bucket.EMPTY);

  @Test
  void identity() {
    var f = new LinkedHashMap<>(Map.of("category", "food", "region", "east"));
    var a = new Query(Query.BASE, q(0, 1).end(), Query.Op.AVG, f);
    var b = new Query(Query.BASE, q(0, 2).end(), Query.Op.AVG, f.reversed());
    f.clear();
    assertEquals(a.hash(), b.hash());
    assertNotEquals(a.hash(), q(0, 1).hash());
    assertThrows(
        IllegalArgumentException.class,
        () -> new Query(Query.BASE.plusNanos(1), b.end(), a.op(), f));
    assertThrows(
        IllegalArgumentException.class,
        () -> new Query(Query.BASE, b.end(), a.op(), Map.of("region", "' or true")));
    assertThrows(IllegalArgumentException.class, () -> q(0, 0));
    assertEquals("2.500000", new Bucket(2, 5, 1L, 4L).value(Query.Op.AVG).toString());
  }

  @Test
  void gapsExpiryAndLru() {
    AtomicLong time = new AtomicLong();
    var e = new Engine(empty, Policy.LRU, 480 * 6, time::get, 2);
    e.query(q(1, 2));
    e.query(q(4, 1));
    assertEquals(
        List.of(new Span(0, 1), new Span(3, 4), new Span(5, 6)), e.query(q(0, 6)).fetched());
    assertTrue(e.query(q(1, 1)).fetched().isEmpty());
    e.query(q(6, 1));
    assertEquals("miss", e.query(q(2, 1)).states().getFirst());
    time.set(2);
    assertEquals("expired", e.query(q(1, 1)).states().getFirst());
    assertEquals(2880, e.stats().used());
  }

  @Test
  @Timeout(10)
  void concurrentMissAndInvalidation() throws Exception {
    var version = new AtomicLong();
    var e =
        new Engine(
            (q, a, b) -> Collections.nCopies(b - a, new Bucket(1, version.get(), 0L, 0L)),
            Policy.LRU,
            4800);
    try (var pool = Executors.newFixedThreadPool(8)) {
      var tasks = Collections.<Callable<Answer>>nCopies(50, () -> e.query(q(1, 8)));
      for (var f : pool.invokeAll(tasks)) assertEquals(0, f.get().rows().getFirst().sum());
      assertEquals(1, e.stats().calls());
      List<Future<?>> results = new ArrayList<>();
      for (int i = 0; i < 200; i++) {
        int j = i % 7;
        results.add(pool.submit(() -> e.query(q(j, 8))));
        if (i % 10 == 0) results.add(pool.submit(() -> e.mutate(version::incrementAndGet)));
      }
      for (var f : results) f.get();
      assertEquals(20, e.query(q(1, 8)).rows().getFirst().sum());
      assertTrue(e.stats().used() <= 4800);
    }
  }
}
