package ai.chronos;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "SCALE", matches = "true")
class ScaleTest {
  @Autowired JdbcTemplate db;

  @Transactional
  @ParameterizedTest
  @ValueSource(ints = {10000, 100000, 1000000})
  void sizes(int size) throws Exception {
    // Run only on this test's transactional connection. The temp relation shadows public.sales.
    var sql = Files.readString(Path.of("../database/001.sql"));
    sql =
        sql.substring(sql.indexOf("CREATE TABLE sales"))
            .replace("CREATE TABLE sales", "CREATE TEMP TABLE sales")
            .replace(":'rows'", Integer.toString(size));
    assertTrue(sql.startsWith("CREATE TEMP TABLE sales"));
    db.execute(sql);
    assertEquals(size, db.queryForObject("select count(*) from pg_temp.sales", Integer.class));
    var source = Source.postgres(db);
    var mapper = new ObjectMapper();
    var truth = source.fetch(EngineTest.q(0, 744), 0, 744);
    try (var file = Files.newBufferedWriter(Path.of("target/rows-" + size + ".ndjson"))) {
      for (int seed : new int[] {307, 308}) {
        var r = new Random(seed);
        var queries = new ArrayList<Query>();
        for (int i = 0; i < 90; i++)
          queries.add(EngineTest.q(i < 30 ? i : i < 60 ? r.nextInt(720) : 400 + r.nextInt(35), 12));
        var policies =
            List.of(
                Engine.Policy.NONE,
                Engine.Policy.LRU,
                Engine.Policy.AI_NEIGHBOR,
                Engine.Policy.FOREST);
        for (var p : seed == 307 ? policies : policies.reversed()) {
          var e = new Engine(source, p, 480 * 48, Planner.Mode.DP);
          long[] samples = new long[queries.size()];
          for (int i = 0; i < queries.size(); i++) {
            var q = queries.get(i);
            long start = System.nanoTime();
            var a = e.query(q);
            samples[i] = System.nanoTime() - start;
            assertEquals(truth.subList(q.first(), q.first() + q.length()), a.rows());
          }
          Arrays.sort(samples);
          file.write(
              mapper.writeValueAsString(
                      Map.of(
                          "rows",
                          size,
                          "seed",
                          seed,
                          "stats",
                          e.stats(),
                          "p50",
                          Bench.percentile(samples, .5),
                          "p95",
                          Bench.percentile(samples, .95),
                          "p99",
                          Bench.percentile(samples, .99)))
                  + "\n");
        }
      }
    }
  }
}
