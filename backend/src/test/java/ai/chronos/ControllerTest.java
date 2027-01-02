package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import ai.chronos.Engine.Policy;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

class ControllerTest {
  @Test
  void warmupCooldownAndBoundedHistory() {
    var controller = new PolicyController(PolicyController.Mode.RULE, 1);
    Engine e = AdaptiveTest.newEngine(Policy.LRU, 24);
    for (int block = 1; block <= 70; block++) {
      for (int n = 0; n < 64; n++) {
        var req = q(n % 4 * 24, 12);
        var event = controller.observe(req, e.query(req), e.stats());
        assertEquals(n == 63, event.isPresent());
      }
      if (block == 1) assertEquals(Policy.LRU, controller.current());
      if (block == 2) {
        assertEquals(Policy.EXACT, controller.current());
        e = AdaptiveTest.newEngine(controller.current(), 24);
      }
      if (block == 3 || block == 4)
        assertEquals("cooldown", controller.history().getLast().reason());
    }
    assertEquals(64, controller.history().size());
    assertEquals(7, controller.history().getFirst().block());
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "CONTROL", matches = "true")
  void compare() throws Exception {
    var mapper = new ObjectMapper();
    try (var log = Files.newBufferedWriter(Path.of("target/control.ndjson"))) {
      for (int seed : new int[] {821, 822})
        for (int capacity : new int[] {24, 96}) {
          var order = new ArrayList<>(List.of(Bench.Workload.values()));
          Collections.shuffle(order, new Random(seed));
          var modes = new ArrayList<>(PolicyController.ARMS.stream().map(Enum::name).toList());
          modes.addAll(List.of("RULE", "BANDIT"));
          if (seed % 2 == 0) Collections.reverse(modes);
          for (String mode : modes) {
            var selector =
                switch (mode) {
                  case "RULE", "BANDIT" ->
                      new PolicyController(PolicyController.Mode.valueOf(mode), seed);
                  default -> null;
                };
            var engine =
                AdaptiveTest.newEngine(
                    selector == null ? Policy.valueOf(mode) : selector.current(), capacity);
            var random = new Random(seed);
            for (int block = 0; block < 60; block++) {
              long calls = 0, read = 0, infer = 0, overhead = 0, time = 0;
              long[] timings = new long[64];
              PolicyController.Decision decision = null;
              for (int i = 0; i < 64; i++) {
                var req = Bench.next(order.get(block / 6), (block % 6) * 64 + i, 384, random);
                long start = System.nanoTime();
                var answer = engine.query(req);
                var m = answer.metrics();
                calls += m.calls();
                read += m.retrieved();
                infer += m.inferenceNs();
                long then = System.nanoTime();
                if (selector != null) {
                  decision = selector.observe(req, answer, engine.stats()).orElse(null);
                  if (decision != null && decision.incumbent() != decision.next())
                    engine = AdaptiveTest.newEngine(decision.next(), capacity);
                }
                long end = System.nanoTime();
                overhead += end - then;
                time += timings[i] = end - start;
                assertEquals(
                    Bench.synthetic.fetch(req, req.first(), req.first() + req.length()),
                    answer.rows());
                assertTrue(engine.stats().used() <= capacity * 480);
              }
              Arrays.sort(timings);
              record Row(
                  int seed,
                  int capacity,
                  String mode,
                  int block,
                  String family,
                  long calls,
                  long hours,
                  long inference,
                  long overhead,
                  long nanos,
                  double p95,
                  double work,
                  PolicyController.Decision decision) {}
              log.write(
                  mapper.writeValueAsString(
                          new Row(
                              seed,
                              capacity,
                              mode,
                              block,
                              order.get(block / 6).name(),
                              calls,
                              read,
                              infer,
                              overhead,
                              time,
                              Bench.percentile(timings, .95),
                              calls * Planner.LOCAL.startup() + read * Planner.LOCAL.hour(),
                              decision))
                      + "\n");
            }
          }
        }
    }
  }
}
