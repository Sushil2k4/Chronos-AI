package ai.chronos;

import ai.chronos.Engine.Answer;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/** Acquire a slot before a generation lease. Followers never own other flights. */
public final class Coordinator {
  private final ReentrantReadWriteLock generation = new ReentrantReadWriteLock(true);
  private final ConcurrentMap<Query, CompletableFuture<Answer>> flights = new ConcurrentHashMap<>();
  private final Semaphore slots = new Semaphore(16);
  private final LongAdder joined = new LongAdder(),
      errors = new LongAdder(),
      busy = new LongAdder(),
      waiting = new LongAdder(),
      timeouts = new LongAdder();

  public record Load(
      int active,
      int flights,
      long shared,
      long errors,
      long overloaded,
      long waitNs,
      long timeouts) {}

  Load snapshot() {
    return new Load(
        16 - slots.availablePermits(),
        flights.size(),
        joined.sum(),
        errors.sum(),
        busy.sum(),
        waiting.sum(),
        timeouts.sum());
  }

  void mutate(Runnable update) {
    if (generation.getReadHoldCount() > 0)
      throw new IllegalStateException("Cannot upgrade an active query");
    var exclusive = generation.writeLock();
    exclusive.lock();
    try {
      update.run();
    } finally {
      exclusive.unlock();
    }
  }

  Answer run(Query key, boolean share, Supplier<Answer> task) {
    if (generation.getReadHoldCount() > 0 || generation.isWriteLockedByCurrentThread())
      throw new IllegalStateException("Recursive engine access");
    if (!slots.tryAcquire()) {
      busy.increment();
      throw new RejectedExecutionException();
    }
    var read = generation.readLock();
    long start = System.nanoTime();
    try {
      if (!read.tryLock(20, TimeUnit.SECONDS)) throw new TimeoutException();
      try {
        waiting.add(System.nanoTime() - start);
        if (!share) return task.get();
        var mine = new CompletableFuture<Answer>();
        var running = flights.putIfAbsent(key, mine);
        if (running != null) {
          joined.increment();
          long then = System.nanoTime();
          try {
            return running.get(20, TimeUnit.SECONDS).asFollower();
          } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) throw r;
            throw new CompletionException(e.getCause());
          } finally {
            waiting.add(System.nanoTime() - then);
          }
        }
        try {
          var answer = task.get();
          mine.complete(answer);
          return answer;
        } catch (RuntimeException | Error e) {
          mine.completeExceptionally(e);
          throw e;
        } finally {
          flights.remove(key, mine);
        }
      } finally {
        read.unlock();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      errors.increment();
      throw new CancellationException();
    } catch (TimeoutException e) {
      timeouts.increment();
      throw new RejectedExecutionException("Timed out", e);
    } catch (RuntimeException e) {
      errors.increment();
      throw e;
    } finally {
      slots.release();
    }
  }
}
