package ai.chronos;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class DriftTest {
  @Test
  void shift() {
    var e = new Engine(Bench.synthetic, Engine.Policy.LRU, 4800);
    for (int i = 0; i < 500; i++)
      e.query(EngineTest.q(0, i < 209 ? 4 : i < 325 ? 7 : i < 459 ? 22 : 33));
    assertEquals(1, e.drift.snapshot().windows());
    assertFalse(e.drift.snapshot().alarm());
    for (int i = 0; i < 500; i++) e.query(EngineTest.q(0, 48));
    assertTrue(e.drift.snapshot().alarm());
    assertEquals(0, e.drift.snapshot().progress());
  }
}
