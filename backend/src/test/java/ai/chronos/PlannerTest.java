package ai.chronos;

import static org.junit.jupiter.api.Assertions.*;

import ai.chronos.Engine.*;
import ai.chronos.Planner.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class PlannerTest {
  static double brute(List<Span> gaps, int i, Cost cost) {
    if (i == gaps.size()) return 0;
    double best = Double.POSITIVE_INFINITY;
    for (int j = i; j < gaps.size(); j++)
      best =
          Math.min(
              best,
              cost.estimate(gaps.get(j).to() - gaps.get(i).from()) + brute(gaps, j + 1, cost));
    return best;
  }

  @Test
  void exhaustivePartitions() {
    var random = new Random(3);
    for (int t = 0; t < 1000; t++) {
      var g = new ArrayList<Span>();
      for (int i = 0; i < 20; i += 2) if (random.nextBoolean()) g.add(new Span(i, i + 1));
      var c = new Cost(random.nextInt(10), 1 + random.nextInt(5));
      var plan = Planner.plan(g, 0, 20, Mode.DP, c);
      assertEquals(brute(g, 0, c), Planner.total(plan.reads(), c));
      for (var s : g)
        assertTrue(plan.reads().stream().anyMatch(r -> r.from() <= s.from() && r.to() >= s.to()));
    }
  }

  @Test
  void bounded() {
    var g = new ArrayList<Span>();
    for (int i = 0; i < 744; i += 2) g.add(new Span(i, i + 1));
    var p = Planner.plan(g, 0, 744, Mode.DP, new Cost(2, 1));
    assertTrue(p.bounded());
    assertEquals(List.of(new Span(0, 743)), p.reads());
    for (double v : new double[] {Double.NaN, Double.MAX_VALUE, -1, 0, Double.POSITIVE_INFINITY})
      assertThrows(IllegalArgumentException.class, () -> new Cost(1, v));
    assertThrows(
        IllegalArgumentException.class,
        () -> Planner.plan(List.of(new Span(-1, 2)), 0, 3, Mode.DP, Planner.LOCAL));
  }

  @Test
  void allModesPreserveResults() {
    for (var mode : Mode.values()) {
      var e = new Engine(Bench.synthetic, Policy.LRU, 480 * 18, mode);
      var r = new Random(14);
      for (int i = 0; i < 300; i++) {
        var q = EngineTest.q(r.nextInt(24), r.nextInt(32) + 1);
        assertEquals(
            Bench.synthetic.fetch(q, q.first(), q.first() + q.length()), e.query(q).rows());
      }
    }
  }
}
