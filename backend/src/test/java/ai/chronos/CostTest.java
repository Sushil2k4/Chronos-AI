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

class CostTest {
  @Test
  void schema() throws Exception {
    assertNotNull(CostModel.LIVE);
    for (String data :
        new String[] {"{}", "null", "{\"version\":\"cost-1\"}", "{\"version\":\"old\"}"})
      assertThrows(
          RuntimeException.class, () -> CostModel.parse(new ObjectMapper().readTree(data)));
  }
}

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "BRIDGE", matches = "true")
class BridgeTest {
  @Autowired JdbcTemplate db;

  @Test
  void replay() throws Exception {
    var src = Source.postgres(db);
    var mapper = new ObjectMapper();
    try (var out = Files.newBufferedWriter(Path.of("target/bridge.ndjson"))) {
      for (var filters :
          List.of(
              Map.<String, String>of(),
              Map.of("event", "return", "category", "tech", "region", "west"))) {
        var q = new Query(Query.BASE, Query.BASE.plusSeconds(600 * 3600L), Query.Op.AVG, filters);
        var truth = src.fetch(q, 0, 600);
        for (int i = 0; i < 10; i++)
          for (int gap : new int[] {16, 120, 300, 400, 540}) {
            var modes =
                List.of(
                    Planner.Mode.DP,
                    Planner.Mode.LEARNED,
                    Planner.Mode.INDIVIDUAL,
                    Planner.Mode.COVER);
            for (var mode : i % 2 == 0 ? modes : modes.reversed()) {
              var e = new Engine(src, Engine.Policy.LRU, 600 * 480, mode);
              e.query(
                  new Query(
                      Query.BASE.plusSeconds(3600),
                      Query.BASE.plusSeconds((gap + 1) * 3600L),
                      q.op(),
                      filters));
              var a =
                  e.query(
                      new Query(
                          Query.BASE, Query.BASE.plusSeconds((gap + 2) * 3600L), q.op(), filters));
              assertEquals(truth.subList(0, gap + 2), a.rows());
              out.write(
                  mapper.writeValueAsString(
                          Map.of(
                              "gap",
                              gap,
                              "trial",
                              i,
                              "mode",
                              mode,
                              "sparse",
                              !filters.isEmpty(),
                              "trace",
                              a.metrics()))
                      + "\n");
            }
          }
      }
    }
  }
}
