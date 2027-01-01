package ai.chronos;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "PREFETCH", matches = "true")
class PrefetchTest {
  @Autowired JdbcTemplate db;

  @Test
  void evaluate() throws Exception {
    var pg = Source.postgres(db);
    var mapper = new ObjectMapper();
    try (var out = Files.newBufferedWriter(Path.of("target/prefetch.ndjson"))) {
      for (int seed : new int[] {412, 411})
        for (String family : List.of("ROLLING", "RANDOM", "SWITCH")) {
          var truth = pg.fetch(EngineTest.q(0, 744), 0, 744);
          var modes = List.of(Prefetch.Mode.values());
          for (var mode : seed == 412 ? modes : modes.reversed()) {
            var controller = new Prefetch(mode);
            var e = new Engine(pg, Engine.Policy.LRU, 48 * 480, Planner.Mode.COVER);
            var random = new Random(seed);
            int useful = 0, issued = 0, reads = 0, foreground = 0, covered = 0;
            long[] lat = new long[120];
            long start = System.nanoTime();
            Set<Integer> speculative = new HashSet<>();
            for (int i = 0; i < lat.length; i++) {
              int first =
                  family.equals("ROLLING") || family.equals("SWITCH") && i < 60
                      ? i
                      : random.nextInt(720);
              var q = EngineTest.q(first, 12);
              long before = System.nanoTime();
              var a = e.query(q);
              lat[i] = System.nanoTime() - before;
              foreground += a.metrics().calls();
              assertEquals(truth.subList(first, first + 12), a.rows());
              boolean used = false;
              for (int j = first; j < first + 12; j++)
                if (speculative.remove(j) && a.states().get(j - first).equals("hit")) {
                  useful++;
                  used = true;
                }
              if (used) covered++;
              var next = controller.propose(q);
              if (next.isPresent()) {
                var candidate = next.get();
                var response = e.query(candidate);
                var m = response.metrics();
                reads += m.calls();
                issued += m.missing();
                for (var g : m.gaps()) for (int h = g.from(); h < g.to(); h++) speculative.add(h);
              }
              speculative.removeIf(
                  h -> !e.store.items.containsKey(new Store.Key(q.identity(), h, 1)));
              assertTrue(e.stats().used() <= 480 * 48 && speculative.size() <= 48);
            }
            long wall = System.nanoTime() - start;
            Arrays.sort(lat);
            assertTrue(reads <= 30 && issued <= 120 && useful <= issued);
            record Row(
                int seed,
                String family,
                Prefetch.Mode mode,
                int useful,
                int wasted,
                int covered,
                int speculativeCalls,
                int demandCalls,
                double p95,
                long wallNs,
                Engine.Stats stats) {}
            out.write(
                mapper.writeValueAsString(
                        new Row(
                            seed,
                            family,
                            mode,
                            useful,
                            issued - useful,
                            covered,
                            reads,
                            foreground,
                            Bench.percentile(lat, .95),
                            wall,
                            e.stats()))
                    + "\n");
          }
        }
    }
  }
}
