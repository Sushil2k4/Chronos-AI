package ai.chronos;

import ai.chronos.Engine.Span;
import java.util.*;

/** Ordered partitions of maximal gaps. All costs are in nanoseconds. */
public final class Planner {
  public enum Mode {
    LEGACY,
    INDIVIDUAL,
    NEAR,
    COVER,
    FULL,
    DP,
    LEARNED
  }

  public record Cost(double startup, double hour) {
    public Cost {
      if (!Double.isFinite(startup)
          || !Double.isFinite(hour)
          || startup < 0
          || hour <= 0
          || startup > 1e13
          || hour > 1e13) throw new IllegalArgumentException();
    }

    double estimate(int length) {
      return startup + hour * length;
    }
  }

  // Medians for 1 and 128 hours in the first 400 calibration requests, pooled across filters.
  static final Cost LOCAL =
      new Cost(2519400 - (3280400 - 2519400) / 127., (3280400 - 2519400) / 127.);

  public record Plan(Mode mode, List<Span> reads, Map<Mode, Double> estimatesNs, boolean bounded) {}

  static double total(List<Span> reads, Cost cost) {
    double sum = 0;
    for (var span : reads) sum += cost.estimate(span.to() - span.from());
    return sum;
  }

  static List<Span> greedy(List<Span> gaps, double threshold) {
    var out = new ArrayList<Span>();
    for (var s : gaps) {
      if (!out.isEmpty() && s.from() - out.getLast().to() <= threshold) {
        s = new Span(out.removeLast().from(), s.to());
      }
      out.add(s);
    }
    return List.copyOf(out);
  }

  static List<Span> optimal(List<Span> gaps, Cost cost) {
    int k = gaps.size();
    // With affine cost, bridging a gap saves exactly startup - hour * bridge length.
    if (k > 64) return greedy(gaps, cost.startup / cost.hour);
    double[] dp = new double[k + 1];
    int[] prior = new int[k + 1];
    for (int j = 1; j <= k; j++) {
      dp[j] = Double.POSITIVE_INFINITY;
      for (int i = 0; i < j; i++) {
        double proposed = dp[i] + cost.estimate(gaps.get(j - 1).to() - gaps.get(i).from());
        if (proposed < dp[j]) {
          dp[j] = proposed;
          prior[j] = i;
        }
      }
    }
    var spans = new ArrayList<Span>();
    for (int i = k; i > 0; i = prior[i])
      spans.add(new Span(gaps.get(prior[i]).from(), gaps.get(i - 1).to()));
    return List.copyOf(spans.reversed());
  }

  public static Plan plan(List<Span> gaps, int from, int to, Mode mode, Cost cost) {
    Objects.requireNonNull(mode);
    Objects.requireNonNull(cost);
    if (from < 0 || to > 744 || from >= to || gaps.size() > 372)
      throw new IllegalArgumentException();
    int prev = from - 1;
    for (var s : gaps) {
      if (s.from() <= prev || s.from() >= s.to() || s.to() > to)
        throw new IllegalArgumentException();
      prev = s.to();
    }
    if (gaps.isEmpty()) return new Plan(mode, List.of(), Map.of(mode, 0.), false);
    var cover = List.of(new Span(gaps.getFirst().from(), gaps.getLast().to()));
    var candidates = new EnumMap<Mode, List<Span>>(Mode.class);
    candidates.put(Mode.LEGACY, gaps.size() > 4 ? cover : gaps);
    candidates.put(Mode.INDIVIDUAL, gaps);
    candidates.put(Mode.NEAR, greedy(gaps, 2));
    candidates.put(Mode.COVER, cover);
    candidates.put(Mode.FULL, List.of(new Span(from, to)));
    candidates.put(Mode.DP, optimal(gaps, cost));
    if (mode == Mode.LEARNED) candidates.put(mode, candidates.get(Mode.DP));
    var estimates = new EnumMap<Mode, Double>(Mode.class);
    candidates.forEach((m, reads) -> estimates.put(m, total(reads, cost)));
    return new Plan(
        mode, List.copyOf(candidates.get(mode)), Map.copyOf(estimates), gaps.size() > 64);
  }
}
