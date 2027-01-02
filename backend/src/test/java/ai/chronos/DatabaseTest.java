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

  @Test
  @Transactional
  void independentSqlOracle() {
    // Use a transaction-local fixture including exact edges, a microsecond boundary,
    // a filtered row and an empty hour. The public seed remains untouched.
    db.execute("create temp table sales (like public.sales including all) on commit drop");
    db.execute(
        """
        insert into sales(ts,cents,category,region,segment,quantity,event)
        select ts, amount,'books',region,'consumer',1,'sale'
        from (values
         ('2026-01-01T00:00:00Z'::timestamptz,11,'east'),
         ('2026-01-01T00:30:00Z',12,'east'),
         ('2026-01-01T00:59:59.999999Z',15,'east'),
         ('2026-01-01T01:00:00Z',900,'west'),
         ('2026-01-01T02:00:00Z',100,'east'),
         ('2026-01-01T03:00:00Z',700,'east')
        ) as seed(ts,amount,region)
        """);
    var expected =
        db.queryForList(
            """
            select count(s.cents) as n,sum(s.cents) as total,min(s.cents) as low,
                   max(s.cents) as high,round(avg(s.cents),6) as average
            from generate_series('2026-01-01T00:00:00Z'::timestamptz,
                 '2026-01-01T02:00:00Z'::timestamptz,interval '1 hour') h
            left join pg_temp.sales s on s.ts>=h and s.ts<h+interval '1 hour'
               and s.region='east' and s.category='books'
            group by h order by h
            """);
    assertEquals(3, expected.size());
    assertEquals("12.666667", expected.getFirst().get("average").toString());
    for (var mode : Planner.Mode.values())
      for (var policy : Policy.values()) {
        var e = new Engine(Source.postgres(db), policy, 480 * 8, mode);
        for (var op : Query.Op.values()) {
          var column =
              switch (op) {
                case COUNT -> "n";
                case SUM -> "total";
                case MIN -> "low";
                case MAX -> "high";
                case AVG -> "average";
              };
          var query =
              new Query(
                  Query.BASE, q(0, 3).end(), op, Map.of("region", "east", "category", "books"));
          e.query(new Query(q(1, 1).start(), q(1, 1).end(), op, query.filters()));
          for (int pass = 0; pass < 2; pass++) {
            var rows = e.query(query).rows();
            for (int i = 0; i < 3; i++)
              assertEquals(
                  Objects.toString(expected.get(i).get(column)),
                  Objects.toString(rows.get(i).value(op)),
                  mode + " " + policy + " " + op + " hour " + i);
          }
        }
      }
  }
}
