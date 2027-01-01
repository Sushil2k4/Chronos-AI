package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import ai.chronos.Engine.Policy;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "PG_TEST", matches = "true")
class DatabaseTest {
  @Autowired JdbcTemplate db;

  @Test
  @Transactional
  void replay() {
    Source pg = Source.postgres(db);
    assertTrue(db.queryForObject("select count(*) from sales", Long.class) >= 10000);
    for (var policy : Policy.values()) {
      var engine = new Engine(pg, policy, 480 * 18);
      Random rnd = new Random(42);
      for (int i = 0; i < 180; i++) {
        var r = q(rnd.nextInt(25), 1 + rnd.nextInt(20));
        var query =
            new Query(
                r.start(),
                r.end(),
                Query.Op.values()[(i / 12) % 5],
                (i / 6) % 3 == 0 ? Map.of("region", "east", "event", "return") : Map.of());
        assertEquals(
            pg.fetch(query, query.first(), query.first() + query.length()),
            engine.query(query).rows());
        assertTrue(engine.stats().used() <= 480 * 18);
      }
      if (policy == Policy.LRU) assertTrue(engine.stats().partial() > 0);
    }
    var engine = new Engine(pg, Policy.LRU, 480);
    var before = engine.query(q(0, 1)).rows().getFirst().sum();
    engine.mutate(
        () ->
            db.update(
                "update sales set cents=cents+1 where id=(select min(id) from sales where"
                    + " ts<'2026-01-01 01:00 UTC')"));
    assertEquals(before + 1, engine.query(q(0, 1)).rows().getFirst().sum());
  }
}
