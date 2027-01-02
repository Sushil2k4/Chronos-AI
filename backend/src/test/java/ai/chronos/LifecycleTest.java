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

class DemandTest {
  @Test
  void retentionAndIntegrity() {
    var log = new DemandLog(2);
    var e = AdaptiveTest.newEngine(Engine.Policy.LRU, 24);
    for (int i = 0; i < 3; i++) {
      var q = EngineTest.q(i, 3);
      log.record(q, e.query(q));
    }
    assertEquals(2, log.snapshot().getFirst().sequence());
    assertEquals(2, log.snapshot().size());
    assertThrows(
        IllegalArgumentException.class,
        () -> log.record(EngineTest.q(0, 3), e.query(EngineTest.q(1, 3))));
  }
}

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "LIFECYCLE", matches = "collect|validate")
class LifecycleTest {
  @Autowired JdbcTemplate db;
  static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void replay() throws Exception {
    boolean collect = System.getenv("LIFECYCLE").equals("collect");
    Source pg = Source.postgres(db);
    var random = new Random(841);
    List<Query> requests = new ArrayList<>();
    for (int i = 0; i < 1800; i++)
      requests.add(Bench.next(Bench.Workload.values()[(i / 60) % 10], i % 60, 60, random));
    var log = new DemandLog(1800);
    var models = new ArrayList<Predictor>();
    models.add(Predictor.LIVE);
    var results = new ArrayList<Map<String, Object>>();
    if (!collect)
      models.add(new Predictor(JSON.readTree(Path.of("target/candidate.json").toFile())));
    var oracle = new HashMap<String, List<Source.Bucket>>();
    for (int cap : collect ? new int[] {48} : new int[] {24, 96}) {
      for (var model : models) {
        assertNotNull(model);
        var engine = new Engine(pg, Engine.Policy.AI_NEIGHBOR, cap * 480, Planner.Mode.DP);
        engine.model = model;
        for (var req : requests.subList(collect ? 0 : 1200, 1800)) {
          var truth = oracle.computeIfAbsent(req.identity(), k -> pg.fetch(req, 0, 744));
          var answer = engine.query(req);
          assertEquals(truth.subList(req.first(), req.first() + req.length()), answer.rows());
          if (collect) log.record(req, answer);
        }
        var stats = engine.stats();
        assertEquals(0, stats.fallback());
        results.add(
            Map.of(
                "capacity",
                cap,
                "champion",
                model == Predictor.LIVE,
                "calls",
                stats.calls(),
                "hours",
                stats.retrieved(),
                "work",
                stats.calls() * Planner.LOCAL.startup() + stats.retrieved() * Planner.LOCAL.hour(),
                "ns",
                stats.inferenceNs() / (double) stats.predictions(),
                "requests",
                stats.requests()));
      }
    }
    if (collect) JSON.writeValue(Path.of("target/demand.json").toFile(), log.snapshot());
    else {
      var digest = java.security.MessageDigest.getInstance("SHA-256");
      JSON.writeValue(
          Path.of("target/validation.json").toFile(),
          Map.of(
              "results",
              results,
              "digest",
              HexFormat.of()
                  .formatHex(digest.digest(Files.readAllBytes(Path.of("target/candidate.json"))))));
    }
  }
}
