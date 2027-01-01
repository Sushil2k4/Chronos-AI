package ai.chronos;

import ai.chronos.Engine.Policy;
import ai.chronos.Source.Bucket;
import java.util.*;
import java.util.concurrent.*;

public class Bench {
  public enum Workload {
    DASHBOARD,
    ROLLING,
    ZIPF,
    RANDOM,
    SCAN,
    BURST,
    HOT,
    SHIFT,
    SPARSE,
    OVERLAP
  }

  public record Config(
      Workload workload,
      int requests,
      int hours,
      int workers,
      int seed,
      boolean simulation,
      Planner.Mode planner) {
    public Config {
      if (planner == null) planner = Planner.Mode.LEGACY;
    }

    public Config(
        Workload workload, int requests, int hours, int workers, int seed, boolean simulation) {
      this(workload, requests, hours, workers, seed, simulation, Planner.Mode.LEGACY);
    }
  }

  public record Result(
      Config config,
      Engine.Stats stats,
      double medianMs,
      double p95Ms,
      double p99Ms,
      double perSecond,
      int mismatches,
      Coordinator.Load load) {}

  static Query next(Workload w, int i, int n, Random r) {
    int len = 12;
    int from =
        switch (w) {
          case DASHBOARD -> r.nextInt(4) * 24;
          case ROLLING -> i % 720;
          case ZIPF -> {
            double u = r.nextDouble() * 5.1873775;
            int k = 1;
            while (k < 100 && u > 1.0 / k) {
              u -= 1.0 / k;
              k++;
            }
            yield (k - 1) * 7;
          }
          case RANDOM, SPARSE -> r.nextInt(730);
          case SCAN -> {
            if (i % 10 == 9) {
              len = 192;
              yield 100 + r.nextInt(450);
            }
            yield r.nextInt(3) * 12;
          }
          case BURST -> (i / 20 * 57) % 700 + r.nextInt(5);
          case HOT -> (i / 25 * 60) % 660 + r.nextInt(30);
          case SHIFT -> (i < n / 2 ? 0 : 550) + r.nextInt(50);
          case OVERLAP -> r.nextInt(20);
        };
    return new Query(
        Query.BASE.plusSeconds(from * 3600L),
        Query.BASE.plusSeconds((from + len) * 3600L),
        Query.Op.AVG,
        w == Workload.SPARSE
            ? Map.of("event", "return", "category", "tech", "region", "west")
            : Map.of());
  }

  static final Source synthetic =
      (q, a, b) -> {
        var rows = new ArrayList<Bucket>();
        for (int i = a; i < b; i++) {
          long count = q.filters().isEmpty() ? 10 + i % 13 : i % 7 == 0 ? 1 : 0;
          rows.add(count == 0 ? Bucket.EMPTY : new Bucket(count, count * i, (long) i, (long) i));
        }
        return rows;
      };

  static double percentile(long[] sorted, double p) {
    return sorted[(int) Math.ceil(p * sorted.length) - 1] / 1e6;
  }

  public static List<Result> run(Source pg, Config c, List<Policy> policies) throws Exception {
    int n = c.requests;
    Source src = c.simulation ? synthetic : pg;
    var random = new Random(c.seed);
    List<Query> queries = new ArrayList<>();
    // Precompute the complete snapshot once per signature, outside the timed loop.
    var sample = next(c.workload, 0, n, new Random(c.seed));
    var truth =
        src.fetch(
            new Query(
                Query.BASE, Query.BASE.plusSeconds(744 * 3600L), sample.op(), sample.filters()),
            0,
            744);
    for (int i = 0; i < n; i++) queries.add(next(c.workload, i, n, random));
    var results = new ArrayList<Result>();
    for (var policy : policies) {
      var warm = new Engine(src, policy, c.hours * 480, c.planner);
      for (var q : queries.subList(0, Math.min(n, 10))) warm.query(q);
      var e = new Engine(src, policy, c.hours * 480, c.planner);
      long[] times = new long[n];
      var bad = new java.util.concurrent.atomic.AtomicInteger();
      var cursor = new java.util.concurrent.atomic.AtomicInteger();
      long start = System.nanoTime();
      try (var executor = Executors.newFixedThreadPool(c.workers)) {
        List<Future<?>> jobs = new ArrayList<>();
        for (int w = 0; w < c.workers; w++)
          jobs.add(
              executor.submit(
                  () -> {
                    for (int i = cursor.getAndIncrement(); i < n; i = cursor.getAndIncrement()) {
                      var q = queries.get(i);
                      long t = System.nanoTime();
                      var a = e.query(q);
                      times[i] = System.nanoTime() - t;
                      if (!a.rows().equals(truth.subList(q.first(), q.first() + q.length())))
                        bad.incrementAndGet();
                    }
                  }));
        for (var job : jobs) job.get();
      }
      double rate = n * 1e9 / (System.nanoTime() - start);
      Arrays.sort(times);
      results.add(
          new Result(
              c,
              e.stats(),
              percentile(times, .5),
              percentile(times, .95),
              percentile(times, .99),
              rate,
              bad.get(),
              e.load()));
    }
    return results;
  }
}
