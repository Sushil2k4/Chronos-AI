package ai.chronos;

import static org.junit.jupiter.api.Assertions.*;

import ai.chronos.Engine.*;
import ai.chronos.Planner.Mode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "STUDY", matches = ".+")
class StudyTest {
  @Autowired JdbcTemplate db;

  @Test
  void run() throws Exception {
    String study = System.getenv("STUDY");
    boolean planner = study.equals("planner");
    var modes =
        planner
            ? List.of(Mode.INDIVIDUAL, Mode.NEAR, Mode.LEGACY, Mode.COVER, Mode.DP)
            : List.of(Mode.DP);
    var policies =
        study.equals("forest")
            ? List.of(Policy.LRU, Policy.AI, Policy.FOREST)
            : planner
                ? List.of(Policy.LRU, Policy.AI)
                : List.of(
                    Policy.LRU,
                    Policy.COST,
                    Policy.AI,
                    Policy.NEIGHBOR,
                    Policy.AI_NEIGHBOR,
                    Policy.AI_ADMIT,
                    Policy.AI_EVICT);
    int[] sizes = planner ? new int[] {48} : new int[] {24, 96};
    int[] seeds =
        study.equals("forest")
            ? new int[] {611, 612}
            : planner ? new int[] {31, 72} : new int[] {318, 417};
    var output = Path.of("target/" + study + ".ndjson");
    Source src = Source.postgres(db);
    var mapper = new ObjectMapper();
    try (var file = Files.newBufferedWriter(output)) {
      for (int seed : seeds)
        for (var w : Bench.Workload.values()) {
          int n = 60;
          var random = new Random(seed);
          var queries = new ArrayList<Query>();
          for (int i = 0; i < n; i++) queries.add(Bench.next(w, i, n, random));
          var truth = src.fetch(queries.getFirst(), 0, 744);
          for (int size : sizes)
            for (var p : seed == seeds[0] ? policies : policies.reversed())
              for (var mode : seed == seeds[0] ? modes : modes.reversed()) {
                var warm = new Engine(src, p, size * 480, mode);
                for (var q : queries.subList(0, 5)) warm.query(q);
                var e = new Engine(src, p, size * 480, mode);
                long[] samples = new long[n];
                long plan = 0, gaps = 0, extra = 0, redundant = 0;
                long start = System.nanoTime();
                for (int i = 0; i < n; i++) {
                  var q = queries.get(i);
                  long then = System.nanoTime();
                  var a = e.query(q);
                  samples[i] = System.nanoTime() - then;
                  assertEquals(truth.subList(q.first(), q.first() + q.length()), a.rows());
                  assertTrue(e.stats().used() <= size * 480);
                  plan += a.planningNs();
                  var m = a.metrics();
                  gaps += m.gaps().size();
                  extra += Math.max(0, m.calls() - 1);
                  redundant += m.redundant();
                }
                double rate = n * 1e9 / (System.nanoTime() - start);
                Arrays.sort(samples);
                record Trial(
                    int seed,
                    Bench.Workload family,
                    int hours,
                    Mode mode,
                    Stats stats,
                    long planningNs,
                    long gaps,
                    long extra,
                    long redundant,
                    double perSecond,
                    double p50,
                    double p95,
                    double p99) {}
                file.write(
                    mapper.writeValueAsString(
                            new Trial(
                                seed,
                                w,
                                size,
                                mode,
                                e.stats(),
                                plan,
                                gaps,
                                extra,
                                redundant,
                                rate,
                                Bench.percentile(samples, .5),
                                Bench.percentile(samples, .95),
                                Bench.percentile(samples, .99)))
                        + "\n");
              }
        }
    }
  }
}
