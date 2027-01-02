package ai.chronos;

import ai.chronos.Source.Bucket;
import ai.chronos.Store.*;
import java.util.*;
import java.util.function.LongSupplier;

public final class Engine {
  public enum Policy {
    NONE,
    EXACT,
    LRU,
    COST,
    AI,
    NEIGHBOR,
    AI_NEIGHBOR,
    AI_ADMIT,
    AI_EVICT,
    FOREST
  }

  public record Span(int from, int to) {}

  public record Answer(
      String identity,
      String hash,
      int first,
      List<Bucket> rows,
      List<String> states,
      List<Span> fetched,
      Trace metrics,
      Planner.Plan plan,
      long planningNs,
      boolean shared) {
    Answer asFollower() {
      return new Answer(
          identity, hash, first, rows, states, fetched, metrics, plan, planningNs, true);
    }
  }

  public record Trace(
      int requested,
      int hits,
      int missing,
      List<Span> gaps,
      double meanGap,
      int maxGap,
      double fragmentation,
      int calls,
      int retrieved,
      int redundant,
      long dbNs,
      long lookupNs,
      long mergeNs,
      long inferenceNs,
      long totalNs) {}

  public record Stats(
      Policy policy,
      long requests,
      long full,
      long partial,
      long requested,
      long reused,
      long retrieved,
      long calls,
      long dbNs,
      long lookupNs,
      long mergeNs,
      long totalNs,
      long evictions,
      long rejected,
      long used,
      int capacity,
      long generation,
      long predictions,
      long fallback,
      long inferenceNs) {}

  final Drift drift = new Drift();
  final Coordinator coordinator = new Coordinator();

  public Coordinator.Load load() {
    return coordinator.snapshot();
  }

  final Source source;
  final Planner.Mode mode;

  public Engine(Source source, Policy policy, int bytes, Planner.Mode mode) {
    this(source, policy, bytes, System::nanoTime, 300_000_000_000L, mode);
  }

  final Policy policy;
  final Store store;
  final LongSupplier clock;
  final long ttl;
  long tick,
      full,
      partial,
      requested,
      reused,
      retrieved,
      calls,
      dbNs,
      lookupNs,
      mergeNs,
      totalNs,
      generation;

  public Engine(Source source, Policy policy, int bytes) {
    this(source, policy, bytes, System::nanoTime, 300_000_000_000L);
  }

  Engine(Source source, Policy policy, int bytes, LongSupplier clock, long ttl) {
    this(source, policy, bytes, clock, ttl, Planner.Mode.LEGACY);
  }

  Engine(Source source, Policy policy, int bytes, LongSupplier clock, long ttl, Planner.Mode mode) {
    this.mode = Objects.requireNonNull(mode);
    this.source = source;
    this.policy = Objects.requireNonNull(policy);
    store = new Store(bytes);
    if (policy == Policy.NEIGHBOR || policy == Policy.AI_NEIGHBOR) store.bonus = 1;
    this.clock = clock;
    this.ttl = ttl;
  }

  public synchronized Stats stats() {
    return new Stats(
        policy,
        tick,
        full,
        partial,
        requested,
        reused,
        retrieved,
        calls,
        dbNs,
        lookupNs,
        mergeNs,
        totalNs,
        store.evictions,
        store.rejected,
        store.used,
        store.capacity,
        generation,
        predictions,
        fallback,
        inferenceNs);
  }

  public void mutate(Runnable write) {
    coordinator.mutate(() -> invalidate(write));
  }

  private synchronized void invalidate(Runnable write) {
    try {
      write.run();
    } finally {
      store.clear();
      history.clear();
      generation++;
    }
  }

  static List<Span> gaps(List<Bucket> rows, int first) {
    var spans = new ArrayList<Span>();
    for (int i = 0; i < rows.size(); ) {
      if (rows.get(i) != null) {
        i++;
        continue;
      }
      int begin = i++;
      while (i < rows.size() && rows.get(i) == null) i++;
      spans.add(new Span(first + begin, first + i));
    }
    return spans;
  }

  static Trace trace(
      int n,
      int hits,
      List<Span> raw,
      List<Span> spans,
      long db,
      long lookup,
      long merge,
      long inference,
      long begin) {
    int missing = n - hits, max = 0, read = 0;
    for (var gap : raw) max = Math.max(max, gap.to - gap.from);
    for (var s : spans) read += s.to - s.from;
    return new Trace(
        n,
        hits,
        missing,
        raw,
        raw.isEmpty() ? 0 : (double) missing / raw.size(),
        max,
        missing == 0 ? 0 : (double) raw.size() / missing,
        spans.size(),
        read,
        read - missing,
        db,
        lookup,
        merge,
        inference,
        System.nanoTime() - begin);
  }

  record Access(long last, int prior) {}

  final LinkedHashMap<Key, Access> history = new LinkedHashMap<>();
  Predictor model = Predictor.LIVE;
  long predictions, fallback, inferenceNs;

  Entry score(
      Key key, int offset, int length, List<Bucket> rows, long born, int hits, double cost) {
    if (policy == Policy.AI
        || policy == Policy.AI_NEIGHBOR
        || policy == Policy.AI_ADMIT
        || policy == Policy.AI_EVICT
        || policy == Policy.FOREST) {
      long start = System.nanoTime();
      var a = history.remove(key);
      int prior = a == null ? 0 : a.prior();
      long gap = a == null ? 1000 : Math.min(1000, tick - a.last());
      history.putLast(key, new Access(tick, Math.min(Integer.MAX_VALUE - 1, prior + 1)));
      if (history.size() > 8192) history.pollFirstEntry();
      double p =
          policy == Policy.FOREST
              ? (Forest.LIVE == null
                  ? Double.NaN
                  : Forest.LIVE.predict(
                      Math.log1p(gap),
                      Math.log1p(prior),
                      Math.log1p(length),
                      (double) offset / length))
              : model == null
                  ? Double.NaN
                  : model.predict(
                      Math.log1p(gap),
                      Math.log1p(prior),
                      Math.log1p(length),
                      (double) offset / length);
      inferenceNs += System.nanoTime() - start;
      if (Double.isFinite(p)) {
        predictions++;
        return new Entry(rows, born, tick, hits, p, p * cost / 480, cost);
      }
      fallback++;
    }
    return new Entry(
        rows,
        born,
        tick,
        hits,
        null,
        (1 + Math.log1p(hits)) * cost / (384 + 96 * rows.size()),
        cost);
  }

  public Answer query(Query q) {
    return query(q, true);
  }

  // Package-local research control. Never bypass admission or generation leases.
  Answer query(Query q, boolean shareExact) {
    return coordinator.run(q, shareExact && policy != Policy.NONE, () -> execute(q));
  }

  private Answer execute(Query q) {
    long dbTime = 0, mergeTime = 0, inferTime = 0;
    long begin = System.nanoTime(), now = clock.getAsLong();
    int n = q.length(), first = q.first(), stride = policy == Policy.EXACT ? n : 1;
    String id = q.identity();

    var rows = new ArrayList<Bucket>(Collections.nCopies(n, null));
    var states = new ArrayList<>(Collections.nCopies(n, "miss"));
    int hits = 0;
    synchronized (this) {
      tick++;
      requested += n;
      drift.add(n);
      long before = inferenceNs;
      if (policy != Policy.NONE)
        for (int i = 0; i < n; i += stride) {
          var key = new Key(id, first + i, stride);
          var e = store.items.get(key);
          if (e == null) continue;
          if (now - e.born() >= ttl) {
            store.remove(key);
            Collections.fill(states.subList(i, i + stride), "expired");
            continue;
          }
          if (stride == 1) rows.set(i, e.rows().getFirst());
          else Collections.copy(rows.subList(i, i + stride), e.rows());
          if (stride == 1) states.set(i, "hit");
          else Collections.fill(states.subList(i, i + stride), "hit");
          hits += stride;
          store.items.put(key, score(key, i, n, e.rows(), e.born(), e.hits() + 1, e.cost()));
        }
      inferTime += inferenceNs - before;
    }
    var raw = List.copyOf(gaps(rows, first));
    long planning = System.nanoTime(), lookup = planning - begin;
    var plan =
        Planner.plan(
            raw,
            first,
            first + n,
            mode,
            mode == Planner.Mode.LEARNED ? CostModel.estimate(q) : Planner.LOCAL);
    List<Span> spans = plan.reads();
    long planningNs = System.nanoTime() - planning;

    for (var span : spans) {
      long start = System.nanoTime();
      var data = source.fetch(q, span.from, span.to);
      long elapsed = System.nanoTime() - start;
      dbTime += elapsed;
      synchronized (this) {
        calls++;
        retrieved += data.size();
        dbNs += elapsed;
        long before = inferenceNs;
        long merge = System.nanoTime();
        if (data.size() != span.to - span.from) throw new IllegalStateException();
        for (int j = 0; j < data.size(); j += stride) {
          int i = span.from - first + j;
          if (rows.get(i) != null) continue;
          if (stride == 1) rows.set(i, data.get(j));
          else Collections.copy(rows, data);
          if (policy != Policy.NONE) {
            // Stable estimate of aggregation work, independent of noisy wall times.
            var part = stride == 1 ? List.of(data.get(j)) : List.copyOf(data);
            double cost = 10;
            for (int b = 0; b < part.size(); b++) cost += part.get(b).count();
            var key = new Key(id, first + i, stride);
            store.put(key, score(key, i, n, part, now, 0, cost), policy, tick);
          }
        }
        mergeTime += System.nanoTime() - merge;
        inferTime += inferenceNs - before;
      }
    }

    var answer =
        new Answer(
            id,
            q.hash(),
            first,
            List.copyOf(rows),
            List.copyOf(states),
            List.copyOf(spans),
            trace(n, hits, raw, spans, dbTime, lookup, mergeTime, inferTime, begin),
            plan,
            planningNs,
            false);
    synchronized (this) {
      if (hits == n) full++;
      else if (hits > 0) partial++;
      reused += hits;
      lookupNs += lookup;
      mergeNs += mergeTime;
      totalNs += System.nanoTime() - begin;
    }
    return answer;
  }
}
