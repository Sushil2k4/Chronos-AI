package ai.chronos;

import static org.junit.jupiter.api.Assertions.*;

import ai.chronos.Engine.Policy;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Trace simulator. Scores use only preceding windows. Each switch starts cold. */
@EnabledIfEnvironmentVariable(named = "ADAPT", matches = "true")
class AdaptiveTest {
  static final List<Policy> candidates =
      List.of(
          Policy.LRU,
          Policy.EXACT,
          Policy.COST,
          Policy.NEIGHBOR,
          Policy.AI_NEIGHBOR,
          Policy.FOREST);

  static Engine newEngine(Policy policy, int size) {
    return new Engine(Bench.synthetic, policy, size * 480, Planner.Mode.DP);
  }

  static double charge(Engine.Answer a) {
    var m = a.metrics();
    return m.calls() * Planner.LOCAL.startup() + m.retrieved() * Planner.LOCAL.hour();
  }

  @Test
  void compare() throws Exception {
    var mapper = new ObjectMapper();
    try (var file = Files.newBufferedWriter(Path.of("target/adaptive.ndjson"))) {
      for (int seed : new int[] {6111, 6112})
        for (int size : new int[] {24, 96}) {
          var random = new Random(seed);
          var fixed = candidates.stream().map(p -> newEngine(p, size)).toList();
          int active = 0, cooldown = 0;
          var live = newEngine(candidates.get(active), size);
          for (int block = 0; block < 100; block++) {
            var family = Bench.Workload.values()[(block / 10) % 10];
            double[] costs = new double[fixed.size()];
            int calls = 0, read = 0;
            long overhead = 0;
            for (int i = 0; i < 64; i++) {
              var q = Bench.next(family, (block % 10) * 64 + i, 640, random);
              var a = live.query(q);
              assertEquals(Bench.synthetic.fetch(q, q.first(), q.first() + q.length()), a.rows());
              calls += a.metrics().calls();
              read += a.metrics().retrieved();
              long start = System.nanoTime();
              for (int j = 0; j < fixed.size(); j++) costs[j] += charge(fixed.get(j).query(q));
              overhead += System.nanoTime() - start;
            }
            int best = 0;
            for (int j = 1; j < costs.length; j++) if (costs[j] < costs[best]) best = j;
            boolean change = cooldown == 0 && costs[best] < .85 * costs[active];
            file.write(
                mapper.writeValueAsString(
                        Map.of(
                            "seed",
                            seed,
                            "capacity",
                            size,
                            "block",
                            block,
                            "workload",
                            family,
                            "policy",
                            candidates.get(active),
                            "change",
                            change,
                            "calls",
                            calls,
                            "read",
                            read,
                            "shadowCost",
                            costs,
                            "shadowNs",
                            overhead))
                    + "\n");
            if (change) {
              active = best;
              cooldown = 2;
              live = newEngine(candidates.get(active), size);
            } else if (cooldown > 0) cooldown--;
          }
        }
    }
  }
}
