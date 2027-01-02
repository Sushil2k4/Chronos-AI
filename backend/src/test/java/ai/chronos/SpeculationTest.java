package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

class SpeculationTest {
  @Test
  @Timeout(15)
  void cancelledSpeculationCannotPinAdmission() throws Exception {
    var engine = new Engine(Bench.synthetic, Engine.Policy.LRU, 480 * 48, Planner.Mode.COVER);
    try (var worker = new Speculation(engine, () -> true, 100, 400)) {
      for (int i = 0; i < 24; i++) worker.submit(predict(worker, 8 * i)).cancel(false);
      boolean accepted = false;
      for (int i = 24; i < 60 && !accepted; i++) {
        Thread.sleep(2);
        accepted = worker.submit(predict(worker, 8 * i)).get(2, TimeUnit.SECONDS).isPresent();
      }
      assertTrue(accepted);
    }
  }

  static Speculation.Proposal predict(Speculation s, int base) {
    Optional<Speculation.Proposal> p = Optional.empty();
    for (int i = 0; i < 8; i++) p = s.observe(q(base + i, 12));
    return p.orElseThrow();
  }

  @Test
  @Timeout(12)
  void staleBusyAndBudget() throws Exception {
    var ok = new AtomicBoolean(false);
    var e = new Engine(Bench.synthetic, Engine.Policy.LRU, 480 * 48, Planner.Mode.COVER);
    try (var spec = new Speculation(e, ok::get, 1, 4)) {
      assertTrue(spec.submit(predict(spec, 0)).get().isEmpty());
      ok.set(true);
      var p = predict(spec, 8);
      e.mutate(() -> {});
      assertTrue(spec.submit(p).get().isEmpty());
      var late = predict(spec, 16);
      var current = predict(spec, 24);
      assertTrue(spec.submit(late).get().isEmpty());
      assertTrue(spec.submit(current).get().isPresent());
      assertTrue(spec.submit(predict(spec, 32)).get().isEmpty());
      assertEquals(1, e.stats().calls());
      assertEquals(4, e.stats().retrieved());
    }
  }
}

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "BUDGET", matches = "true")
class BudgetTest {
  @Autowired JdbcTemplate db;
  @Autowired HikariDataSource pool;

  @Test
  void measure() throws Exception {
    var src = Source.postgres(db);
    var json = new ObjectMapper();
    var truth = new HashMap<String, List<Source.Bucket>>();
    try (var log = Files.newBufferedWriter(Path.of("target/budget.ndjson"))) {
      for (int seed : new int[] {861, 862})
        for (String family :
            List.of(
                "ROLL",
                "VARIABLE",
                "SWITCH",
                "MULTI",
                "BURST",
                "RANDOM",
                "SPARSE",
                "DASH",
                "MIXED"))
          for (boolean enable : new boolean[] {seed % 2 == 0, seed % 2 != 0}) {
            var e = new Engine(src, Engine.Policy.LRU, 48 * 480, Planner.Mode.COVER);
            var random = new Random(seed);
            long[] lat = new long[96];
            int issued = 0, useful = 0, coverage = 0, specCalls = 0, specHours = 0, pollution = 0;
            Set<Store.Key> pending = new HashSet<>();
            long begin = System.nanoTime();
            try (var pre =
                new Speculation(
                    e, () -> pool.getHikariPoolMXBean().getIdleConnections() > 1, 20, 80)) {
              for (int i = 0; i < 96; i++) {
                int first =
                    switch (family) {
                      case "ROLL", "SPARSE", "MULTI" -> i;
                      case "VARIABLE" -> (i / 16) * 48 + (i % 16) * (1 + i / 16 % 3);
                      case "BURST" -> (i / 8) * 50 + random.nextInt(3);
                      case "DASH" -> random.nextInt(4) * 24;
                      case "SWITCH" -> i < 48 ? i : random.nextInt(720);
                      case "MIXED" -> i / 24 % 2 == 0 ? i : random.nextInt(720);
                      default -> random.nextInt(720);
                    };
                var ref = q(first, 12);
                var req =
                    family.equals("SPARSE") || family.equals("MULTI") && i / 12 % 2 == 0
                        ? new Query(
                            ref.start(),
                            ref.end(),
                            ref.op(),
                            Map.of("category", "tech", "region", "west"))
                        : ref;
                var rows = truth.computeIfAbsent(req.identity(), k -> src.fetch(req, 0, 744));
                long t = System.nanoTime();
                var a = e.query(req);
                lat[i] = System.nanoTime() - t;
                assertEquals(rows.subList(first, first + 12), a.rows());
                boolean used = false;
                for (int h = first; h < first + 12; h++)
                  if (pending.remove(new Store.Key(req.identity(), h, 1))
                      && a.states().get(h - first).equals("hit")) {
                    used = true;
                    useful++;
                  }
                if (used) coverage++;
                if (enable) {
                  var p = pre.observe(req);
                  if (p.isPresent()) {
                    long before = e.stats().evictions();
                    var result = pre.submit(p.get()).get(20, TimeUnit.SECONDS);
                    if (result.isPresent()) {
                      var m = result.get().metrics();
                      specCalls += m.calls();
                      specHours += m.retrieved();
                      issued += m.missing();
                      pollution += e.stats().evictions() - before;
                      for (var gap : m.gaps())
                        for (int h = gap.from(); h < gap.to(); h++)
                          pending.add(new Store.Key(req.identity(), h, 1));
                    }
                  }
                }
                pending.removeIf(k -> !e.store.items.containsKey(k));
                assertTrue(e.stats().used() <= 48 * 480);
              }
            }
            assertTrue(specCalls <= 20 && specHours <= 80 && useful <= issued);
            long total = System.nanoTime() - begin;
            Arrays.sort(lat);
            record Trial(
                int seed,
                String family,
                boolean enabled,
                long calls,
                long hours,
                int speculative,
                int specHours,
                int useful,
                int wasted,
                int covered,
                int evictionsDuringPrefetch,
                double p95,
                long wall) {}
            log.write(
                json.writeValueAsString(
                        new Trial(
                            seed,
                            family,
                            enable,
                            e.stats().calls(),
                            e.stats().retrieved(),
                            specCalls,
                            specHours,
                            useful,
                            issued - useful,
                            coverage,
                            pollution,
                            Bench.percentile(lat, .95),
                            total))
                    + "\n");
          }
    }
  }
}
