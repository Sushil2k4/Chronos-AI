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

/** One bounded pacing thread, eight prestarted readers. No worker sleeps before a query. */
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=4")
@EnabledIfEnvironmentVariable(named = "PACING", matches = "true")
class SpacingTest {
  @Autowired JdbcTemplate db;

  record Sample(long actual, long late, long elapsed) {}

  record Run(
      int seed,
      int stepUs,
      boolean edge,
      long calls,
      long hours,
      long joins,
      double arrivalGapMs,
      double late95,
      double service95,
      double deadline95) {}

  @Test
  @Timeout(120)
  void profile() throws Exception {
    var pg = Source.postgres(db);
    var truth = pg.fetch(q(0, 744), 0, 744);
    var json = new ObjectMapper();
    try (var log = Files.newBufferedWriter(Path.of("target/pacing.ndjson"));
        var pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(8)) {
      pool.prestartAllCoreThreads();
      for (int i = 0; i < 12; i++) pg.fetch(q(0, 16), 0, 16);
      for (int seed = 901; seed <= 906; seed++) {
        var intervals = new ArrayList<>(List.of(0, 250, 500, 1000, 2000, 4000));
        Collections.shuffle(intervals, new Random(seed));
        for (int step : intervals)
          for (boolean share : new boolean[] {seed % 2 == 0, seed % 2 != 0}) {
            var meter = new ArrivalStudyTest.Meter(pg);
            var edge = new OverlapSource(meter);
            var e = new Engine(share ? edge : meter, Engine.Policy.LRU, 0);
            var rng = new Random(seed);
            long[] late = new long[64], service = new long[64], deadline = new long[64];
            long gap = 0;
            for (int wave = 0; wave < 8; wave++) {
              int start = rng.nextInt(700);
              var pending = new ArrayList<Future<Sample>>();
              long base = System.nanoTime();
              for (int i = 0; i < 8; i++) {
                Query query = q(start + i, 16);
                long due = base + step * 1000L * i;
                while (System.nanoTime() < due) Thread.onSpinWait();
                pending.add(
                    pool.submit(
                        () -> {
                          long before = System.nanoTime();
                          var answer = e.query(query);
                          long elapsed = System.nanoTime() - before;
                          assertEquals(
                              truth.subList(query.first(), query.first() + 16), answer.rows());
                          return new Sample(before, before - due, elapsed);
                        }));
              }
              long first = Long.MAX_VALUE, last = Long.MIN_VALUE;
              for (int i = 0; i < 8; i++) {
                var sample = pending.get(i).get(20, TimeUnit.SECONDS);
                first = Math.min(first, sample.actual);
                last = Math.max(last, sample.actual);
                int k = wave * 8 + i;
                late[k] = sample.late;
                service[k] = sample.elapsed;
                deadline[k] = sample.late + sample.elapsed;
              }
              gap += last - first;
            }
            Arrays.sort(late);
            Arrays.sort(service);
            Arrays.sort(deadline);
            assertEquals(0, edge.stats().pending());
            assertEquals(1024L, meter.hours.sum() + edge.stats().joinedHours());
            log.write(
                json.writeValueAsString(
                        new Run(
                            seed,
                            step,
                            share,
                            meter.calls.sum(),
                            meter.hours.sum(),
                            edge.stats().participants(),
                            gap / 56e6,
                            Bench.percentile(late, .95),
                            Bench.percentile(service, .95),
                            Bench.percentile(deadline, .95)))
                    + "\n");
            log.flush();
          }
      }
    }
  }
}
