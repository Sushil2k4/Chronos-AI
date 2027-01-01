package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import ai.chronos.Engine.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

class TraceTest {
  @Test
  void geometry() {
    var e = new Engine(new EngineTest().empty, Policy.LRU, 4800);
    for (int i = 1; i < 9; i += 2) e.query(q(i, 1));
    var t = e.query(q(0, 9)).metrics();
    assertEquals(5, t.gaps().size());
    assertEquals(1, t.calls());
    assertEquals(4, t.redundant());
    assertEquals(1, t.fragmentation());
    assertEquals(1, t.maxGap());
    assertEquals(0, e.query(q(0, 9)).metrics().calls());
  }
}

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "PROFILE_GAPS", matches = "true")
class ProfileTest {
  @Autowired JdbcTemplate db;

  @Test
  void measure() throws Exception {
    var out = Path.of("../benchmarks/v0.2");
    Files.createDirectories(out);
    var src = Source.postgres(db);
    var mapper = new ObjectMapper();
    var random = new Random(712);
    try (var file = Files.newBufferedWriter(out.resolve("calibration.ndjson"))) {
      for (int i = -30; i < 600; i++) {
        int n = new int[] {1, 2, 4, 8, 16, 32, 64, 128, 256, 512}[random.nextInt(10)],
            a = random.nextInt(745 - n);
        var query =
            Bench.next(i % 2 == 0 ? Bench.Workload.SPARSE : Bench.Workload.RANDOM, 0, 100, random);
        long start = System.nanoTime();
        var data = src.fetch(query, a, a + n);
        long ns = System.nanoTime() - start;
        if (i >= 0)
          file.write(
              mapper.writeValueAsString(
                      Map.of(
                          "hours",
                          n,
                          "start",
                          a,
                          "sparse",
                          !query.filters().isEmpty(),
                          "ns",
                          ns,
                          "rows",
                          data.stream().mapToLong(Source.Bucket::count).sum()))
                  + "\n");
      }
    }
    try (var file =
        new java.io.PrintWriter(
            new java.util.zip.GZIPOutputStream(
                Files.newOutputStream(out.resolve("gaps.ndjson.gz"))))) {
      for (int seed : new int[] {123, 456})
        for (var w : Bench.Workload.values()) {
          var sample = Bench.next(w, 0, 100, new Random(seed));
          var truth = src.fetch(sample, 0, 744);
          for (var p : List.of(Policy.NONE, Policy.EXACT, Policy.LRU, Policy.COST, Policy.AI)) {
            var e = new Engine(src, p, 48 * 480);
            random = new Random(seed);
            for (int i = 0; i < 100; i++) {
              var query = Bench.next(w, i, 100, random);
              var a = e.query(query);
              assertEquals(truth.subList(query.first(), query.first() + query.length()), a.rows());
              file.println(
                  mapper.writeValueAsString(
                      Map.of(
                          "seed",
                          seed,
                          "work",
                          w,
                          "policy",
                          p,
                          "i",
                          i,
                          "first",
                          a.first(),
                          "trace",
                          a.metrics())));
            }
          }
        }
      assertFalse(file.checkError());
    }
  }
}
