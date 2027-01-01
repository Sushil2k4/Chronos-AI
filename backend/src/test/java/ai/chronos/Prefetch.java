package ai.chronos;

import java.util.*;

/** Single-threaded research controller. Never attached to the HTTP engine. */
final class Prefetch {
  enum Mode {
    OFF,
    FIXED,
    ROLLING,
    FREQUENT,
    MARKOV,
    ADAPTIVE
  }

  private final Mode mode;
  private final Deque<Integer> deltas = new ArrayDeque<>();
  private Query last;
  private int cooldown;

  Prefetch(Mode mode) {
    this.mode = mode;
  }

  Optional<Query> propose(Query q) {
    Query prev = last;
    last = q;
    if (prev == null || !prev.identity().equals(q.identity()) || prev.length() != q.length()) {
      deltas.clear();
      return Optional.empty();
    }
    int d = q.first() - prev.first();
    if (deltas.size() == 32) deltas.removeFirst();
    deltas.addLast(d);
    if (mode == Mode.OFF || --cooldown > 0) return Optional.empty();
    int stride =
        switch (mode) {
          case OFF -> 0;
          case FIXED -> 1;
          case ROLLING -> d == 1 ? 1 : 0;
          case FREQUENT -> popular(null);
          case MARKOV -> popular(d);
          case ADAPTIVE ->
              deltas.size() >= 16 && Collections.frequency(deltas, 1) >= .8 * deltas.size() ? 1 : 0;
        };
    // Only contiguous forward predictions. One call per four demands, at most four hours.
    if (stride <= 0 || stride > 4) return Optional.empty();
    int start = q.first() + q.length();
    int end = Math.min(744, start + (mode == Mode.FIXED ? 1 : 4));
    if (end <= start) return Optional.empty();
    cooldown = 4;
    return Optional.of(
        new Query(
            Query.BASE.plusSeconds(start * 3600L),
            Query.BASE.plusSeconds(end * 3600L),
            q.op(),
            q.filters()));
  }

  int popular(Integer after) {
    int[] votes = new int[5];
    int n = 0, best = 0;
    Integer previous = null;
    for (int d : deltas) {
      if (after == null || after.equals(previous)) {
        n++;
        if (d > 0 && d <= 4 && ++votes[d] > votes[best]) best = d;
      }
      previous = d;
    }
    return n >= 4 && votes[best] > .6 * n ? best : 0;
  }
}
