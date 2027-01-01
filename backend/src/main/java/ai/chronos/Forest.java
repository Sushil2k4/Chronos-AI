package ai.chronos;

import com.fasterxml.jackson.databind.*;
import java.util.*;

record Forest(String version, List<Tree> trees, List<Vector> vectors) {
  record Vector(double[] x, double p) {}

  record Tree(int[] left, int[] right, int[] features, double[] cut, double[] p) {
    Tree {
      int n = p.length;
      if (n < 1
          || n > 127
          || left.length != n
          || right.length != n
          || features.length != n
          || cut.length != n) throw new IllegalArgumentException();
      for (int i = 0; i < n; i++) {
        if (!Double.isFinite(p[i]) || p[i] < 0 || p[i] > 1 || !Double.isFinite(cut[i]))
          throw new IllegalArgumentException();
        if (left[i] == -1 && right[i] == -1) continue;
        if (left[i] <= i
            || right[i] <= i
            || left[i] >= n
            || right[i] >= n
            || features[i] < 0
            || features[i] >= 4) throw new IllegalArgumentException();
      }
    }

    double predict(double[] x) {
      int i = 0;
      while (left[i] != -1) i = (float) x[features[i]] <= cut[i] ? left[i] : right[i];
      return p[i];
    }
  }

  static final Forest LIVE = load();

  static Forest load() {
    try (var in = Forest.class.getResourceAsStream("/forest.json")) {
      var forest =
          new ObjectMapper()
              .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
              .readValue(in, Forest.class);
      if (!"forest-1".equals(forest.version)
          || forest.trees.size() != 16
          || forest.vectors.isEmpty()) throw new IllegalArgumentException();
      for (var v : forest.vectors) {
        double p = forest.predict(v.x);
        if (!Double.isFinite(p) || !Double.isFinite(v.p) || Math.abs(p - v.p) > 1e-12)
          throw new IllegalArgumentException();
      }
      return forest;
    } catch (Exception e) {
      org.slf4j.LoggerFactory.getLogger(Forest.class).warn("Invalid forest, using COST");
      return null;
    }
  }

  double predict(double... x) {
    if (x.length != 4) return Double.NaN;
    for (double d : x) if (!Double.isFinite(d)) return Double.NaN;
    double p = 0;
    for (var t : trees) p += t.predict(x);
    return p / trees.size();
  }
}
