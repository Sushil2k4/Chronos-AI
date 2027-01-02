package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@Timeout(15)
class OverlapTest {
  @Test
  void sharedEdgesAndIndependentIdentities() throws Exception {
    var entered = new CountDownLatch(2);
    var release = new CountDownLatch(1);
    var src =
        new OverlapSource(
            (q, a, b) -> {
              if (q.filters().isEmpty() && (a == 0 || a == 8)) {
                entered.countDown();
                FlightTest.await(release);
              }
              return Bench.synthetic.fetch(q, a, b);
            });
    var engine = new Engine(src, Engine.Policy.LRU, 0);
    try (var pool = Executors.newFixedThreadPool(6)) {
      var left = pool.submit(() -> engine.query(q(0, 4)));
      var right = pool.submit(() -> engine.query(q(8, 4)));
      FlightTest.await(entered);
      var bridge = pool.submit(() -> engine.query(q(2, 8)));
      var contained = pool.submit(() -> engine.query(q(1, 2)));
      try {
        var other = new Query(Query.BASE, q(0, 2).end(), Query.Op.SUM, Map.of("category", "tech"));
        assertEquals(Bench.synthetic.fetch(other, 0, 2), engine.query(other).rows());
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (src.stats().joinedHours() < 6 && System.nanoTime() < until) Thread.sleep(1);
        assertEquals(6, src.stats().joinedHours());
      } finally {
        release.countDown();
      }
      assertEquals(4, left.get().rows().size());
      assertEquals(4, right.get().rows().size());
      assertEquals(Bench.synthetic.fetch(q(2, 8), 2, 10), bridge.get().rows());
      assertEquals(Bench.synthetic.fetch(q(1, 2), 1, 3), contained.get().rows());
      assertEquals(4, src.stats().calls());
      assertEquals(14, src.stats().hours());
      assertEquals(0, src.stats().pending());
    }
  }

  @Test
  void ownerFailureAndTimeoutAreRecoverable() throws Exception {
    for (boolean fail : new boolean[] {true, false}) {
      var entered = new CountDownLatch(1);
      var release = new CountDownLatch(1);
      var src =
          new OverlapSource(
              (query, a, b) -> {
                if (a == 0) {
                  entered.countDown();
                  FlightTest.await(release);
                  if (fail) throw new IllegalStateException();
                }
                return Bench.synthetic.fetch(query, a, b);
              },
              fail ? 5000 : 25);
      try (var pool = Executors.newFixedThreadPool(2)) {
        var leader = pool.submit(() -> src.fetch(q(0, 8), 0, 8));
        FlightTest.await(entered);
        var waiter = pool.submit(() -> src.fetch(q(2, 4), 2, 6));
        if (fail) {
          long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
          while (src.stats().joinedHours() == 0 && System.nanoTime() < until) Thread.sleep(1);
          release.countDown();
          assertThrows(ExecutionException.class, leader::get);
          assertInstanceOf(
              CompletionException.class,
              assertThrows(ExecutionException.class, waiter::get).getCause());
        } else {
          try {
            assertInstanceOf(
                RejectedExecutionException.class,
                assertThrows(ExecutionException.class, waiter::get).getCause());
          } finally {
            release.countDown();
          }
          assertEquals(8, leader.get().size());
        }
        assertEquals(0, src.stats().pending());
        assertEquals(4, src.fetch(q(2, 4), 2, 6).size());
      }
    }
  }

  @Test
  void interiorDoesNotSplitOneCall() throws Exception {
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var src =
        new OverlapSource(
            (query, a, b) -> {
              if (a == 2) {
                entered.countDown();
                FlightTest.await(release);
              }
              return Bench.synthetic.fetch(query, a, b);
            });
    try (var pool = Executors.newSingleThreadExecutor()) {
      var small = pool.submit(() -> src.fetch(q(2, 2), 2, 4));
      FlightTest.await(entered);
      try {
        assertEquals(8, src.fetch(q(0, 8), 0, 8).size());
      } finally {
        release.countDown();
      }
      assertEquals(2, small.get().size());
      assertEquals(2, src.stats().calls());
      assertEquals(2, src.stats().redundantInterior());
    }
  }
}

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "EDGE_STUDY", matches = "true")
class EdgeStudyTest {
  @Autowired JdbcTemplate db;

  @Test
  void replay() throws Exception {
    Source pg = Source.postgres(db);
    var truth = pg.fetch(q(0, 744), 0, 744);
    var writer = new ObjectMapper();
    try (var out = Files.newBufferedWriter(Path.of("target/edges.ndjson"))) {
      for (int seed : new int[] {705, 706})
        for (boolean tight : new boolean[] {true, false})
          for (int workers : new int[] {2, 4, 8})
            for (boolean share : new boolean[] {seed == 705, seed != 705}) {
              var src = new OverlapSource(pg);
              var e = new Engine(share ? src : pg, Engine.Policy.LRU, 0);
              long[] lat = new long[160];
              var random = new Random(seed);
              long start = System.nanoTime();
              try (var pool = Executors.newFixedThreadPool(workers)) {
                for (int base = 0; base < lat.length; base += workers) {
                  var barrier = new CyclicBarrier(workers);
                  var jobs = new ArrayList<Future<Long>>();
                  int origin = random.nextInt(500);
                  for (int j = 0; j < workers; j++) {
                    var query = q(origin + j * (tight ? 1 : 25), 24);
                    jobs.add(
                        pool.submit(
                            () -> {
                              barrier.await(10, TimeUnit.SECONDS);
                              long begin = System.nanoTime();
                              var a = e.query(query);
                              long elapsed = System.nanoTime() - begin;
                              assertEquals(
                                  truth.subList(query.first(), query.first() + 24), a.rows());
                              return elapsed;
                            }));
                  }
                  for (int j = 0; j < workers; j++)
                    lat[base + j] = jobs.get(j).get(20, TimeUnit.SECONDS);
                }
              }
              long wall = System.nanoTime() - start;
              Arrays.sort(lat);
              long calls = share ? src.stats().calls() : e.stats().calls();
              long hours = share ? src.stats().hours() : e.stats().retrieved();
              assertEquals(0, src.stats().pending());
              assertEquals(0, e.load().shared());
              assertEquals(160 * 24, hours + src.stats().joinedHours());
              assertTrue(calls <= 160);
              record Trial(
                  int seed,
                  boolean tight,
                  int workers,
                  boolean share,
                  long calls,
                  long hours,
                  OverlapSource.Stats physical,
                  double p50,
                  double p95,
                  double p99,
                  double rate) {}
              out.write(
                  writer.writeValueAsString(
                          new Trial(
                              seed,
                              tight,
                              workers,
                              share,
                              calls,
                              hours,
                              share ? src.stats() : null,
                              Bench.percentile(lat, .5),
                              Bench.percentile(lat, .95),
                              Bench.percentile(lat, .99),
                              lat.length * 1e9 / wall))
                      + "\n");
            }
    }
  }
}
