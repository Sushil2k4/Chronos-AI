package ai.chronos;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;

/**
 * Experimental physical-read boundary. Use one instance per Engine so its generation lease covers
 * the entire lifetime of every shared read.
 */
final class OverlapSource implements Source {
  private record Flight(String identity, int lo, int hi, CompletableFuture<List<Bucket>> future) {}

  private record Slice(Flight flight, int lo, int hi) {}

  private record Reservation(Flight owned, List<Slice> borrowed) {}

  record Stats(
      long calls,
      long hours,
      long joinedHours,
      long participants,
      long reservationNs,
      long redundantInterior,
      long dbNs,
      long waitNs,
      int pending) {}

  private final Source origin;
  private final List<Flight> active = new ArrayList<>();
  private final LongAdder calls = new LongAdder(),
      hours = new LongAdder(),
      joined = new LongAdder(),
      participants = new LongAdder(),
      reservationNs = new LongAdder(),
      interior = new LongAdder(),
      dbNs = new LongAdder(),
      waitNs = new LongAdder();
  private final long timeout;

  OverlapSource(Source origin) {
    this(origin, 20000);
  }

  OverlapSource(Source origin, long timeoutMs) {
    this.origin = Objects.requireNonNull(origin);
    this.timeout = timeoutMs;
  }

  synchronized Stats stats() {
    return new Stats(
        calls.sum(),
        hours.sum(),
        joined.sum(),
        participants.sum(),
        reservationNs.sum(),
        interior.sum(),
        dbNs.sum(),
        waitNs.sum(),
        active.size());
  }

  // Borrow edges only. A prior read strictly inside our request must not turn
  // one planned SQL call into two. Never wait while holding the registry lock.
  private synchronized Reservation reserve(String identity, int from, int to) {
    var slices = new ArrayList<Slice>();
    int left = from, right = to;
    while (left < right) {
      Flight prefix = null, suffix = null;
      for (var f : active)
        if (f.identity.equals(identity)) {
          if (f.lo <= left && f.hi > left && (prefix == null || f.hi > prefix.hi)) prefix = f;
          if (f.hi >= right && f.lo < right && (suffix == null || f.lo < suffix.lo)) suffix = f;
        }
      if (prefix != null) {
        int end = Math.min(right, prefix.hi);
        slices.add(new Slice(prefix, left, end));
        left = end;
      } else if (suffix != null) {
        int start = Math.max(left, suffix.lo);
        slices.add(new Slice(suffix, start, right));
        right = start;
      } else break;
    }
    Flight owned = null;
    if (left < right) {
      if (active.size() >= 16) throw new RejectedExecutionException();
      for (int h = left; h < right; h++) {
        for (var f : active)
          if (f.identity.equals(identity) && h >= f.lo && h < f.hi) {
            interior.increment();
            break;
          }
      }
      owned = new Flight(identity, left, right, new CompletableFuture<>());
      active.add(owned);
    }
    joined.add(to - from - (right - left));
    return new Reservation(owned, slices);
  }

  private List<Bucket> execute(Query q, Flight f) {
    long start = System.nanoTime();
    try {
      calls.increment();
      hours.add(f.hi - f.lo);
      var data = List.copyOf(origin.fetch(q, f.lo, f.hi));
      if (data.size() != f.hi - f.lo) throw new IllegalStateException("Invalid source length");
      f.future.complete(data);
      return data;
    } catch (RuntimeException | Error failure) {
      f.future.completeExceptionally(failure);
      throw failure;
    } finally {
      dbNs.add(System.nanoTime() - start);
      synchronized (this) {
        active.remove(f);
      }
    }
  }

  public List<Bucket> fetch(Query q, int from, int to) {
    if (from < 0 || to > 744 || from >= to) throw new IllegalArgumentException();
    long entered = System.nanoTime();
    var r = reserve(q.identity(), from, to);
    reservationNs.add(System.nanoTime() - entered);
    if (!r.borrowed.isEmpty()) participants.increment();
    // Publish our physical read before awaiting any borrowed data.
    var local = r.owned == null ? List.<Bucket>of() : execute(q, r.owned);
    if (r.borrowed.isEmpty()) return local;
    var result = new ArrayList<Bucket>(Collections.nCopies(to - from, null));
    if (r.owned != null)
      Collections.copy(result.subList(r.owned.lo - from, r.owned.hi - from), local);
    long start = System.nanoTime();
    try {
      for (var part : r.borrowed) {
        var f = part.flight;
        long remaining = TimeUnit.MILLISECONDS.toNanos(timeout) - (System.nanoTime() - entered);
        var data = f.future.get(Math.max(0, remaining), TimeUnit.NANOSECONDS);
        Collections.copy(
            result.subList(part.lo - from, part.hi - from),
            data.subList(part.lo - f.lo, part.hi - f.lo));
      }
      return List.copyOf(result);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new CancellationException();
    } catch (ExecutionException e) {
      throw new CompletionException(e.getCause());
    } catch (TimeoutException e) {
      throw new RejectedExecutionException("Shared read timed out", e);
    } finally {
      waitNs.add(System.nanoTime() - start);
    }
  }
}
