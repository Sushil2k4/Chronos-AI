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
@EnabledIfEnvironmentVariable(named = "PARALLEL", matches = "true")
class ParallelTest {
  @Autowired JdbcTemplate db;

  @Test
  void compare() throws Exception {
    var pg = Source.postgres(db);
    var mapper = new ObjectMapper();
    try (var out = Files.newBufferedWriter(Path.of("target/parallel.ndjson"))) {
      for (int seed : new int[] {123, 456})
        for (int workers : new int[] {1, 2, 4, 8})
          for (var family :
              List.of(Bench.Workload.DASHBOARD, Bench.Workload.OVERLAP, Bench.Workload.RANDOM)) {
            // Zero-byte capacity isolates request sharing from residency. NONE bypasses
            // coordination.
            var c = new Bench.Config(family, 120, 0, workers, seed, false);
            var policies = List.of(Engine.Policy.NONE, Engine.Policy.LRU);
            for (var r : Bench.run(pg, c, seed == 123 ? policies : policies.reversed())) {
              assertEquals(0, r.mismatches());
              assertEquals(c.requests(), r.stats().calls() + r.load().shared());
              assertEquals(0, r.load().errors() + r.load().timeouts() + r.load().overloaded());
              out.write(mapper.writeValueAsString(r) + "\n");
            }
          }
    }
  }
}
