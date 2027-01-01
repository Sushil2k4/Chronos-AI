package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;

class PredictionTest {
  @Test
  void parity() {
    var model = Predictor.LIVE;
    assertTrue(model.info.path("vectors").size() > 10);
    for (var v : model.info.get("vectors")) {
      double[] input = new ObjectMapper().convertValue(v.get("x"), double[].class);
      assertEquals(v.get("p").asDouble(), model.predict(input), 1e-12);
    }
    ObjectNode bad = model.info.deepCopy();
    ((ArrayNode) bad.get("scale")).set(0, DoubleNode.valueOf(0));
    assertThrows(IllegalArgumentException.class, () -> new Predictor(bad));
    assertTrue(Double.isNaN(model.predict(Double.NaN, 0, 0, 0)));
  }

  @Test
  void decisions() {
    var e = new Engine(new EngineTest().empty, Engine.Policy.AI, 480 * 2);
    e.query(q(0, 2));
    e.query(q(0, 2));
    e.query(q(3, 96));
    assertTrue(e.stats().rejected() > 0);
    e.query(q(3, 96));
    assertTrue(e.stats().evictions() > 0);
    assertEquals(196, e.stats().predictions());
    e.model = null;
    e.query(q(100, 1));
    assertEquals(1, e.stats().fallback());
  }
}
