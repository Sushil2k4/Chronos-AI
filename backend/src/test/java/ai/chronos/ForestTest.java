package ai.chronos;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ForestTest {
  @Test
  void parityAndPressure() {
    var forest = Forest.LIVE;
    assertNotNull(forest);
    for (var v : forest.vectors()) assertEquals(v.p(), forest.predict(v.x()), 1e-12);
    assertTrue(Double.isNaN(forest.predict(0, 0, Double.NaN, 0)));
    var e = new Engine(Bench.synthetic, Engine.Policy.FOREST, 960);
    e.query(EngineTest.q(5, 24));
    assertEquals(24, e.stats().predictions());
    assertEquals(22, e.stats().rejected() + e.stats().evictions());
  }

  @Test
  void rejectCycle() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new Forest.Tree(
                new int[] {0}, new int[] {0}, new int[] {0}, new double[] {1}, new double[] {1}));
  }
}
