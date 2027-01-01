package ai.chronos;

import static ai.chronos.Engine.Policy.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class RetentionTest {
  @Test
  void pressure() {
    for (var p : List.of(NEIGHBOR, AI_NEIGHBOR, AI_ADMIT, AI_EVICT)) {
      var e = new Engine(Bench.synthetic, p, 480 * 5);
      e.query(EngineTest.q(0, 5));
      e.query(EngineTest.q(5, 1));
      assertEquals(
          (p == NEIGHBOR || p == AI_NEIGHBOR) ? 2 : 1, e.store.recent.getFirst().multiplier());
      for (int i = 0; i < 100; i++) {
        var q = EngineTest.q(i % 25, 10);
        assertEquals(Bench.synthetic.fetch(q, i % 25, i % 25 + 10), e.query(q).rows());
        assertTrue(e.stats().used() <= 2400);
      }
      assertEquals(64, e.store.recent.size());

      if (p == AI_EVICT) assertEquals(0, e.stats().rejected());
      e.mutate(() -> {});
      assertTrue(e.store.recent.isEmpty());
    }
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "TUNE", matches = "true")
  void validate() throws Exception {
    var lines = new ArrayList<String>();
    lines.add("policy\tweight\tcalls\tread");
    for (var p : List.of(NEIGHBOR, AI_NEIGHBOR))
      for (double weight : new double[] {0, .25, 1, 4}) {
        long calls = 0, read = 0;
        for (int seed : new int[] {901, 902})
          for (int hours : new int[] {24, 96})
            for (var family : Bench.Workload.values()) {
              var e = new Engine(Bench.synthetic, p, 480 * hours, Planner.Mode.DP);
              e.store.bonus = weight;
              var r = new Random(seed);
              for (int i = 0; i < 150; i++) e.query(Bench.next(family, i, 150, r));
              calls += e.stats().calls();
              read += e.stats().retrieved();
            }
        lines.add(p + "\t" + weight + "\t" + calls + "\t" + read);
      }
    Files.write(Path.of("target/tuning.tsv"), lines);
  }
}
