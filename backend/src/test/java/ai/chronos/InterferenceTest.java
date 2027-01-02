package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Post-candidate follow-up. Never wait for speculation on the foreground path. */
@SpringBootTest(
    properties = {
      "spring.datasource.hikari.maximum-pool-size=3",
      "spring.datasource.hikari.minimum-idle=3"
    })
@EnabledIfEnvironmentVariable(named = "INTERFERENCE", matches = "true")
class InterferenceTest {
  @Autowired JdbcTemplate db;
  @Autowired HikariDataSource pool;

  record Trial(
      int seed,
      int pauseMs,
      boolean enabled,
      long calls,
      long hours,
      long full,
      long backgroundCalls,
      long backgroundHours,
      int refused,
      long foregroundNs,
      double p95,
      long wallNs,
      long drainNs) {}

  @Test
  @Timeout(240)
  void replay() throws Exception {
    var mapper = new ObjectMapper();
    var src = Source.postgres(db);
    var reference = src.fetch(q(0, 744), 0, 744);
    try (var log = Files.newBufferedWriter(Path.of("target/interference.ndjson"))) {
      for (int seed = 881; seed <= 886; seed++) {
        int offset = new Random(seed).nextInt(600);
        for (int pause : new int[] {0, 16})
          for (boolean enable : new boolean[] {seed % 2 == 0, seed % 2 != 0}) {
            var engine = new Engine(src, Engine.Policy.LRU, 48 * 480, Planner.Mode.COVER);
            var jobs = new ArrayList<CompletableFuture<Optional<Engine.Answer>>>();
            long[] lat = new long[96];
            long start = System.nanoTime(), end, back = 0, hours = 0, full = 0, foregroundCalls = 0;
            int refused = 0;
            try (var worker =
                new Speculation(
                    engine, () -> pool.getHikariPoolMXBean().getIdleConnections() > 1, 20, 80)) {
              for (int i = 0; i < lat.length; i++) {
                var query = q(offset + i, 12);
                long before = System.nanoTime();
                var result = engine.query(query);
                if (enable) worker.observe(query).ifPresent(p -> jobs.add(worker.submit(p)));
                lat[i] = System.nanoTime() - before;
                assertEquals(reference.subList(offset + i, offset + i + 12), result.rows());
                if (result.metrics().hits() == 12) full++;
                foregroundCalls += result.metrics().calls();
                if (pause != 0 && i < lat.length - 1) Thread.sleep(pause);
              }
              end = System.nanoTime();
              for (var job : jobs) {
                var answer = job.get(20, TimeUnit.SECONDS);
                if (answer.isEmpty()) {
                  refused++;
                  continue;
                }
                var a = answer.get();
                assertEquals(reference.subList(a.first(), a.first() + 4), a.rows());
                back += a.metrics().calls();
                hours += a.metrics().retrieved();
              }
            }
            long drained = System.nanoTime();
            Arrays.sort(lat);
            var stats = engine.stats();
            assertEquals(foregroundCalls + back, stats.calls());
            assertTrue(back <= 20 && hours <= 80 && stats.used() <= stats.capacity());
            assertEquals(0, engine.load().active());
            log.write(
                mapper.writeValueAsString(
                        new Trial(
                            seed,
                            pause,
                            enable,
                            stats.calls(),
                            stats.retrieved(),
                            full,
                            back,
                            hours,
                            refused,
                            Arrays.stream(lat).sum(),
                            Bench.percentile(lat, .95),
                            end - start,
                            drained - end))
                    + "\n");
            log.flush();
          }
      }
    }
  }
}
