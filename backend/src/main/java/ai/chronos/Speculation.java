package ai.chronos;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** Optional one-stream companion for LRU/COVER. A busy worker never queues more reads. */
public final class Speculation implements AutoCloseable {
  public record Proposal(Query query, double confidence, long epoch, long generation) {}

  private final Engine engine;
  private final BooleanSupplier spare;
  private final int maxCalls, maxHours;
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final AtomicBoolean busy = new AtomicBoolean();
  private final Deque<Integer> strides = new ArrayDeque<>();
  private Query last;
  private int calls, hours;
  private long epoch, observations;
  private boolean closed;

  public Speculation(Engine engine, BooleanSupplier spare, int calls, int hours) {
    if (engine.policy != Engine.Policy.LRU
        || engine.mode != Planner.Mode.COVER
        || calls < 0
        || hours < 0) throw new IllegalArgumentException();
    this.engine = engine;
    this.spare = Objects.requireNonNull(spare);
    maxCalls = calls;
    maxHours = hours;
  }

  public synchronized Optional<Proposal> observe(Query q) {
    epoch++;
    observations++;
    var previous = last;
    last = q;
    if (previous == null
        || q.length() != previous.length()
        || !q.identity().equals(previous.identity())) {
      strides.clear();
      return Optional.empty();
    }
    if (strides.size() == 16) strides.removeFirst();
    strides.addLast(q.first() - previous.first());
    int best = 1;
    for (int i = 2; i <= 4; i++)
      if (Collections.frequency(strides, i) > Collections.frequency(strides, best)) best = i;
    double confidence = (double) Collections.frequency(strides, best) / strides.size();
    int start = q.first() + q.length();
    if (closed
        || strides.size() < 5
        || confidence < .8
        || observations % 4 != 0
        || start + 4 > 744
        || q.length() < 4) return Optional.empty();
    return Optional.of(
        new Proposal(
            new Query(q.end(), q.end().plusSeconds(4 * 3600L), q.op(), q.filters()),
            confidence,
            epoch,
            engine.stats().generation()));
  }

  private synchronized boolean admit(Proposal p) {
    var stats = engine.stats();
    if (closed
        || p.epoch() != epoch
        || p.generation() != stats.generation()
        || p.query().length() != 4
        || calls >= maxCalls
        || maxHours - hours < 4
        || stats.capacity() < 480 * 16
        || engine.load().active() != 0
        || !spare.getAsBoolean()) return false;
    calls++;
    hours += 4;
    epoch++;
    return true;
  }

  public synchronized CompletableFuture<Optional<Engine.Answer>> submit(Proposal p) {
    if (closed || !busy.compareAndSet(false, true))
      return CompletableFuture.completedFuture(Optional.empty());
    var result = new CompletableFuture<Optional<Engine.Answer>>();
    executor.execute(
        () -> {
          Optional<Engine.Answer> value = Optional.empty();
          Throwable error = null;
          try {
            if (!result.isCancelled() && admit(p)) value = Optional.of(engine.query(p.query()));
          } catch (RuntimeException | Error failure) {
            error = failure;
          } finally {
            busy.set(false);
          }
          if (error == null) result.complete(value);
          else result.completeExceptionally(error);
        });
    return result;
  }

  public synchronized void close() {
    closed = true;
    epoch++;
    executor.shutdown();
  }
}
