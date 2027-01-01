package ai.chronos;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.slf4j.LoggerFactory;

final class Predictor {
  static final Predictor LIVE = load();

  static Predictor load() {
    try (var in = Predictor.class.getResourceAsStream("/reuse.json")) {
      return new Predictor(new ObjectMapper().readTree(in));
    } catch (Exception e) {
      LoggerFactory.getLogger(Predictor.class).warn("Invalid model, using cost policy");
      return null;
    }
  }

  final JsonNode info;
  final double[] means = new double[4], scales = new double[4], weights = new double[4];
  final double bias;

  Predictor(JsonNode m) {
    info = m;
    if (!"reuse-1".equals(m.path("version").asText())
        || !m.path("features")
            .toString()
            .equals("[\"logGap\",\"logPrior\",\"logLength\",\"position\"]"))
      throw new IllegalArgumentException();
    bias = number(m.get("bias"));
    for (int i = 0; i < 4; i++) {
      means[i] = number(m.path("mean").get(i));
      scales[i] = number(m.path("scale").get(i));
      weights[i] = number(m.path("weights").get(i));
      if (scales[i] <= 0) throw new IllegalArgumentException();
    }
  }

  static double number(JsonNode n) {
    if (n == null || !n.isNumber() || !Double.isFinite(n.doubleValue()))
      throw new IllegalArgumentException();
    return n.doubleValue();
  }

  double predict(double... x) {
    double z = bias;
    for (int i = 0; i < 4; i++) z += (x[i] - means[i]) / scales[i] * weights[i];
    if (!Double.isFinite(z)) return Double.NaN;
    if (z >= 0) return 1 / (1 + Math.exp(-z));
    double e = Math.exp(z);
    return e / (1 + e);
  }
}
