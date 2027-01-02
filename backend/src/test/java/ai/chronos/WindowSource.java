package ai.chronos;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;

/** Research only. Contiguous union with an immutable upper deadline per batch. */
final class WindowSource implements Source {
  private static final class Batch {
    final Thread owner = Thread.currentThread();
    final String id;
    final long deadline;
    final CompletableFuture<List<Bucket>> result = new CompletableFuture<>();
    int lo, hi;

    Batch(String id, int lo, int hi, long deadline) {
      this.id = id;
      this.lo = lo;
      this.hi = hi;
      this.deadline = deadline;
    }
  }

  final Source db;
  final boolean adaptive;
  final List<Batch> open = new ArrayList<>();
  final LongAdder joined = new LongAdder(), waited = new LongAdder();
  private int recent, samples;

  WindowSource(Source db, boolean adaptive) {
    this.db = db;
    this.adaptive = adaptive;
  }

  synchronized int pending() {
    return open.size();
  }

  private synchronized Batch register(String key, int lo, int hi) {
    long now = System.nanoTime();
    Batch match = null;
    for (var b : open)
      if (now - b.deadline < 0 && b.id.equals(key) && lo <= b.hi && hi >= b.lo) {
        match = b;
        break;
      }
    if (match != null) {
      match.lo = Math.min(lo, match.lo);
      match.hi = Math.max(hi, match.hi);
      joined.increment();
      recent++;
    }
    if (++samples == 32) {
      samples = 16;
      recent /= 2;
    }
    if (match != null) return match;
    if (open.size() >= 16) throw new RejectedExecutionException();
    // Start with short probes and lengthen only after recent successful joins.
    long delay = adaptive && recent * 4 < samples ? 100_000 : 1_000_000;
    var batch = new Batch(key, lo, hi, now + delay);
    open.add(batch);
    return batch;
  }

  private synchronized boolean lead(Batch b) {
    // A cancelled follower cannot retire another caller's batch.
    return b.owner == Thread.currentThread() && open.remove(b);
  }

  public List<Bucket> fetch(Query q, int lo, int hi) {
    if (lo < 0 || lo >= hi || hi > 744) throw new IllegalArgumentException();
    long start = System.nanoTime();
    Batch b = register(q.identity(), lo, hi);
    long remaining;
    while ((remaining = b.deadline - System.nanoTime()) > 0
        && !Thread.currentThread().isInterrupted()) LockSupport.parkNanos(remaining);
    if (lead(b)) {
      waited.add(System.nanoTime() - start);
      try {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        var data = List.copyOf(db.fetch(q, b.lo, b.hi));
        if (data.size() != b.hi - b.lo) throw new IllegalStateException("Incomplete batch");
        b.result.complete(data);
      } catch (RuntimeException | Error e) {
        b.result.completeExceptionally(e);
        throw e;
      }
    } else {
      try {
        b.result.get(
            Math.max(0, TimeUnit.SECONDS.toNanos(20) - (System.nanoTime() - start)),
            TimeUnit.NANOSECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new CancellationException();
      } catch (TimeoutException e) {
        throw new RejectedExecutionException(e);
      } catch (ExecutionException e) {
        throw new CompletionException(e.getCause());
      } finally {
        waited.add(System.nanoTime() - start);
      }
    }
    return List.copyOf(b.result.join().subList(lo - b.lo, hi - b.lo));
  }
}
