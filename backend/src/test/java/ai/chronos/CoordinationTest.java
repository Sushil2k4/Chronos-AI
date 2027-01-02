package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;

@Timeout(12)
class CoordinationTest {
  @Test
  void cancellationDuringReset() throws Exception {
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var version = new AtomicInteger();
    var src =
        new OverlapSource(
            (query, a, b) -> {
              int v = version.get();
              entered.countDown();
              FlightTest.await(release);
              return Collections.nCopies(b - a, new Source.Bucket(1, v, (long) v, (long) v));
            });
    var engine = new Engine(src, Engine.Policy.LRU, 480 * 20);
    try (var workers = Executors.newFixedThreadPool(4)) {
      var lead = workers.submit(() -> engine.query(q(0, 10)));
      try {
        FlightTest.await(entered);
        var follow = workers.submit(() -> engine.query(q(2, 4)));
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (src.stats().participants() == 0 && System.nanoTime() < until) Thread.sleep(1);
        assertEquals(1, src.stats().participants());
        var reset = workers.submit(() -> engine.mutate(version::incrementAndGet));
        assertTrue(follow.cancel(true));
        assertFalse(reset.isDone());
        release.countDown();
        assertEquals(0, lead.get().rows().getFirst().sum());
        reset.get();
        assertEquals(1, engine.query(q(2, 4)).rows().getFirst().sum());
        assertEquals(0, src.stats().pending());
        assertEquals(0, engine.load().active());
      } finally {
        release.countDown();
      }
    }
  }

  @Test
  void failedTailDoesNotPoisonPrefix() throws Exception {
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var source =
        new OverlapSource(
            (req, a, b) -> {
              if (a == 0) {
                entered.countDown();
                FlightTest.await(release);
              }
              if (a == 4) throw new IllegalStateException();
              return Bench.synthetic.fetch(req, a, b);
            });
    try (var pool = Executors.newSingleThreadExecutor()) {
      var first = pool.submit(() -> source.fetch(q(0, 4), 0, 4));
      try {
        FlightTest.await(entered);
        assertThrows(IllegalStateException.class, () -> source.fetch(q(2, 6), 2, 8));
      } finally {
        release.countDown();
      }
      assertEquals(4, first.get().size());
      assertEquals(0, source.stats().pending());
      assertEquals(6, source.fetch(q(2, 6), 2, 8).size());
    }
  }

  @Test
  void failedWindowsAndMalformedReadsRecover() {
    for (boolean adaptive : new boolean[] {true, false}) {
      var attempt = new AtomicInteger();
      var src =
          new WindowSource(
              (req, a, b) ->
                  attempt.getAndIncrement() == 0 ? List.of() : Bench.synthetic.fetch(req, a, b),
              adaptive);
      assertThrows(IllegalStateException.class, () -> src.fetch(q(0, 2), 0, 2));
      assertEquals(0, src.pending());
      assertEquals(2, src.fetch(q(0, 2), 0, 2).size());
    }
  }
}
