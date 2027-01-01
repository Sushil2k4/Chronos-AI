package ai.chronos;

import ai.chronos.Bench.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "REPLAY", matches = "true")
class ReplayTest {
  @Autowired JdbcTemplate db;

  @Test
  void replay() throws Exception {
    for (boolean sim : new boolean[] {true, false}) {
      var all = new ArrayList<Result>();
      for (int seed : new int[] {123, 456})
        for (var w : Workload.values()) {
          var c = new Config(w, sim ? 5000 : 100, 48, w == Workload.OVERLAP ? 4 : 1, seed, sim);
          var policies =
              new ArrayList<>(
                  List.of(
                      Engine.Policy.NONE,
                      Engine.Policy.EXACT,
                      Engine.Policy.LRU,
                      Engine.Policy.COST,
                      Engine.Policy.AI));
          if (seed == 456) Collections.reverse(policies);
          all.addAll(Bench.run(Source.postgres(db), c, policies));
        }
      var out = Path.of("target/replay/" + (sim ? "simulation" : "postgres") + ".json");
      Files.createDirectories(out.getParent());
      new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(out.toFile(), all);
      Assertions.assertEquals(0, all.stream().mapToInt(Result::mismatches).sum());
    }
  }
}
