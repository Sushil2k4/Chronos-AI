package ai.chronos;

import java.util.*;

/** Local single-stream training observations. No filters, result values or customer data. */
public final class DemandLog {
  public record Observation(long sequence, String signature, int first, int length) {}

  private final ArrayDeque<Observation> rows = new ArrayDeque<>();
  private final int bound;
  private long sequence;

  public DemandLog(int bound) {
    if (bound < 1 || bound > 16384) throw new IllegalArgumentException();
    this.bound = bound;
  }

  public synchronized void record(Query q, Engine.Answer answer) {
    if (!answer.identity().equals(q.identity())
        || q.first() != answer.first()
        || q.length() != answer.rows().size()) throw new IllegalArgumentException();
    if (rows.size() == bound) rows.removeFirst();
    rows.addLast(new Observation(++sequence, q.hash(), q.first(), q.length()));
  }

  public synchronized List<Observation> snapshot() {
    return List.copyOf(rows);
  }
}
