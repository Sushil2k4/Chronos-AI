package ai.chronos;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;

/** Non-overlapping samples, measured in leader requests. Diagnostic only. */
final class Drift {
  record Reference(
      double[] reference,
      double threshold,
      int falseAlarms,
      int trials,
      int detections,
      double meanDelay) {}

  record Snapshot(int progress, long windows, Double divergence, Double threshold, boolean alarm) {}

  private static final Reference REF = load();

  static Reference load() {
    try (var in = Drift.class.getResourceAsStream("/drift.json")) {
      var r = new ObjectMapper().readValue(in, Reference.class);
      if (r.reference.length != 4
          || Arrays.stream(r.reference).anyMatch(x -> !(x > 0))
          || !(r.threshold > 0)) return null;
      return r;
    } catch (Exception e) {
      return null;
    }
  }

  private final int[] counts = new int[4];
  private int samples;
  private long windows;
  private Double divergence;

  void add(int length) {
    if (REF == null) return;
    counts[length <= 6 ? 0 : length <= 12 ? 1 : length <= 24 ? 2 : 3]++;
    if (++samples < 500) return;
    double js = 0;
    for (int i = 0; i < 4; i++) {
      double p = REF.reference[i], q = counts[i] / 500., m = (p + q) / 2;
      js += p * Math.log(p / m) / 2;
      if (q > 0) js += q * Math.log(q / m) / 2;
    }
    divergence = js;
    windows++;
    samples = 0;
    Arrays.fill(counts, 0);
  }

  Snapshot snapshot() {
    return new Snapshot(
        samples,
        windows,
        divergence,
        REF == null ? null : REF.threshold,
        divergence != null && divergence > REF.threshold);
  }
}
