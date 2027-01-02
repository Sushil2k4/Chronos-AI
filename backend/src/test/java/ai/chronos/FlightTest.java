package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;

@Timeout(12)
class FlightTest {
  static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(5, TimeUnit.SECONDS));
    } catch (InterruptedException e) {
      throw new AssertionError(e);
    }
  }

  @Test
  void sharesEvenBypassedResultsAndPropagatesFailure() throws Exception {
    for (boolean fail : new boolean[] {true, false}) {
      var attempts = new AtomicInteger();
      var entered = new CountDownLatch(1);
      var release = new CountDownLatch(1);
      var e =
          new Engine(
              (query, a, b) -> {
                int attempt = attempts.incrementAndGet();
                entered.countDown();
                await(release);
                if (fail && attempt == 1) throw new IllegalStateException();
                return Bench.synthetic.fetch(query, a, b);
              },
              Engine.Policy.LRU,
              0);
      try (var pool = Executors.newFixedThreadPool(8)) {
        List<Future<Engine.Answer>> jobs = new ArrayList<>();
        for (int i = 0; i < 8; i++) jobs.add(pool.submit(() -> e.query(q(0, 4))));
        await(entered);
        long end = System.nanoTime() + 3_000_000_000L;
        while (e.load().shared() < 7 && System.nanoTime() < end) Thread.sleep(1);
        release.countDown();
        int shared = 0;
        for (var j : jobs)
          if (fail)
            assertInstanceOf(
                IllegalStateException.class,
                assertThrows(ExecutionException.class, j::get).getCause());
          else if (j.get().shared()) shared++;
        assertEquals(fail ? 0 : 7, shared);
        assertEquals(1, attempts.get());
        assertEquals(0, e.load().flights());
        assertEquals(4, e.query(q(0, 4)).rows().size());
        assertEquals(2, attempts.get());
      }
    }
  }

  @Test
  void parallelReadsAndWriteBarrier() throws Exception {
    var entered = new CountDownLatch(16);
    var release = new CountDownLatch(1);
    var version = new AtomicInteger();
    var e =
        new Engine(
            (query, a, b) -> {
              int v = version.get();
              entered.countDown();
              await(release);
              return Collections.nCopies(b - a, new Source.Bucket(1, v, (long) v, (long) v));
            },
            Engine.Policy.AI,
            480 * 4);
    try (var pool = Executors.newFixedThreadPool(17)) {
      var jobs = new ArrayList<Future<Engine.Answer>>();
      for (int i = 0; i < 16; i++) {
        int k = i;
        jobs.add(pool.submit(() -> e.query(q(k, 3))));
      }
      await(entered);
      assertThrows(RejectedExecutionException.class, () -> e.query(q(50, 1)));
      var write = pool.submit(() -> e.mutate(version::incrementAndGet));
      assertThrows(TimeoutException.class, () -> write.get(50, TimeUnit.MILLISECONDS));
      release.countDown();
      for (var f : jobs) for (var r : f.get().rows()) assertEquals(0, r.sum());
      write.get();
      assertEquals(0, e.stats().used());
      assertEquals(1, e.query(q(0, 3)).rows().getFirst().sum());
      assertEquals(1, e.load().overloaded());
    }
  }

  @Test
  void cancelledWaiterCannotPoisonLeader() throws Exception {
    var start = new CountDownLatch(1);
    var finish = new CountDownLatch(1);
    var stopped = new CountDownLatch(1);
    var leaderCalls = new AtomicInteger();
    var e =
        new Engine(
            (query, a, b) -> {
              leaderCalls.incrementAndGet();
              start.countDown();
              await(finish);
              return Bench.synthetic.fetch(query, a, b);
            },
            Engine.Policy.LRU,
            4800);
    try (var pool = Executors.newFixedThreadPool(3)) {
      var owner = pool.submit(() -> e.query(q(0, 4)));
      await(start);
      var waiter =
          pool.submit(
              () -> {
                try {
                  e.query(q(0, 4));
                } catch (CancellationException cancelled) {
                  if (Thread.currentThread().isInterrupted()) stopped.countDown();
                }
              });
      try {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (e.load().shared() == 0 && System.nanoTime() < until) Thread.sleep(1);
        assertEquals(1, e.load().shared());
        assertTrue(waiter.cancel(true));
        await(stopped);
        assertEquals(1, e.load().flights());
        assertFalse(owner.isDone());
      } finally {
        finish.countDown();
      }
      assertEquals(4, owner.get().rows().size());
      assertTrue(e.query(q(0, 4)).fetched().isEmpty());
      assertEquals(0, e.load().active());
      assertEquals(0, e.load().flights());
      assertEquals(1, leaderCalls.get());
    }
  }

  @Test
  void writeFailureAlsoClearsGeneration() {
    var e = new Engine(Bench.synthetic, Engine.Policy.LRU, 4800);
    e.query(q(2, 2));
    assertThrows(
        IllegalStateException.class,
        () ->
            e.mutate(
                () -> {
                  throw new IllegalStateException();
                }));
    assertEquals(1, e.stats().generation());
    assertEquals(0, e.stats().used());
    assertEquals(1, e.query(q(2, 2)).fetched().size());
  }
}
