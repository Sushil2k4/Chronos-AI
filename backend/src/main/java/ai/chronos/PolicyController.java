package ai.chronos;

import ai.chronos.Engine.Policy;
import java.util.*;

/** Single-stream experimental selector. One bounded history and no shadow stores. */
public final class PolicyController {
  public enum Mode {
    RULE,
    BANDIT
  }

  public record Context(
      double repeats,
      double overlap,
      double length,
      double scans,
      double full,
      double partial,
      double fragments,
      double pressure,
      double dbMs,
      double inferenceMs,
      double rate,
      double popularity,
      double shared,
      double drift) {}

  public record Decision(
      String version,
      long block,
      Policy incumbent,
      Policy next,
      int cooldown,
      String reason,
      Context context,
      double loss) {}

  static final List<Policy> ARMS =
      List.of(
          Policy.LRU,
          Policy.EXACT,
          Policy.NEIGHBOR,
          Policy.AI_NEIGHBOR,
          Policy.COST,
          Policy.FOREST);
  static final int BLOCK = 64;
  private final Mode mode;
  private final Random random;
  private final Deque<Decision> audit = new ArrayDeque<>();
  private final Map<String, Integer> signatures = new HashMap<>();
  private final Set<Query> distinct = new HashSet<>();
  private final double[][] mean = new double[4][ARMS.size()];
  private final long[][] visits = new long[4][ARMS.size()];
  private int n, full, partial, fragments, hours, scans, shared, context = -1, cooldown, confirm;
  private long db, infer, began, block;
  private double overlap, work, lastOverlap, lastLoss;
  private Policy current = Policy.LRU, pending;
  private Query prev;

  public PolicyController(Mode mode, long seed) {
    this.mode = Objects.requireNonNull(mode);
    random = new Random(seed);
  }

  public Policy current() {
    return current;
  }

  public List<Decision> history() {
    return List.copyOf(audit);
  }

  private static int bin(Context c) {
    if (c.scans > .03) return 0;
    if (c.repeats > .55 && c.overlap < .4) return 1;
    if (c.overlap > .35) return 2;
    return 3;
  }

  static Policy rule(Context c) {
    if (c.scans > .03 || c.repeats > .55 && c.overlap < .4) return Policy.EXACT;
    if (c.pressure > .90 && c.overlap > .35 && c.partial > .25 && c.inferenceMs < .25)
      return Policy.AI_NEIGHBOR;
    return Policy.LRU;
  }

  private Policy bandit(int state, Policy baseline) {
    if (block % 8 == 0 && block <= 128) return ARMS.get(random.nextInt(ARMS.size()));
    int best = ARMS.indexOf(baseline);
    for (int i = 0; i < ARMS.size(); i++)
      if (visits[state][i] >= 2
          && mean[state][i] + .04 < (visits[state][best] == 0 ? 1 : mean[state][best])) best = i;
    return ARMS.get(best);
  }

  public Optional<Decision> observe(Query q, Engine.Answer answer, Engine.Stats stats) {
    if (stats.policy() != current
        || !answer.identity().equals(q.identity())
        || q.first() != answer.first()
        || q.length() != answer.rows().size())
      throw new IllegalArgumentException("Mismatched observation");
    if (n == 0) began = System.nanoTime();
    n++;
    distinct.add(q);
    signatures.merge(q.identity(), 1, Integer::sum);
    if (prev != null && prev.identity().equals(q.identity()))
      overlap +=
          Math.max(
                  0,
                  Math.min(prev.first() + prev.length(), q.first() + q.length())
                      - Math.max(prev.first(), q.first()))
              / (double) q.length();
    prev = q;
    var m = answer.metrics();
    hours += q.length();
    if (q.length() > 48) scans++;
    if (m.hits() == q.length()) full++;
    else if (m.hits() > 0) partial++;
    fragments += m.gaps().size();
    if (answer.shared()) shared++;
    else {
      db += m.dbNs();
      infer += m.inferenceNs();
      work += m.calls() * Planner.LOCAL.startup() + m.retrieved() * Planner.LOCAL.hour();
    }
    if (n < BLOCK) return Optional.empty();
    double d = n;
    var c =
        new Context(
            1 - distinct.size() / d,
            overlap / d,
            hours / d,
            scans / d,
            full / d,
            partial / d,
            fragments / d,
            stats.used() / (double) Math.max(1, stats.capacity()),
            db / d / 1e6,
            infer / d / 1e6,
            d * 1e9 / Math.max(1, System.nanoTime() - began),
            Collections.max(signatures.values()) / d,
            shared / d,
            Math.abs(overlap / d - lastOverlap));
    double loss = (work + infer) / (d * Planner.LOCAL.estimate(12));
    block++;
    int arm = ARMS.indexOf(current);
    if (context >= 0) {
      long k = ++visits[context][arm];
      mean[context][arm] += (loss - mean[context][arm]) / k;
    }
    context = bin(c);
    Policy next = rule(c);
    String reason = "observe";
    boolean fallback =
        current != Policy.LRU && (c.inferenceMs > .5 || loss > Math.max(.95, 1.5 * lastLoss));
    if (fallback) {
      next = Policy.LRU;
      reason = "regression";
    } else if (cooldown > 0) {
      next = current;
      cooldown--;
      reason = "cooldown";
      confirm = 0;
    } else if (mode == Mode.BANDIT && block % 8 == 0 && block <= 128) {
      next = bandit(context, next);
      reason = "explore";
    } else {
      if (mode == Mode.BANDIT) next = bandit(context, next);
      confirm = pending == next ? confirm + 1 : 1;
      pending = next;
      if (confirm < 2) next = current;
      else reason = mode.name();
    }
    if (next != current) {
      cooldown = 2;
      confirm = 0;
    }
    var event = new Decision("controller-1", block, current, next, cooldown, reason, c, loss);
    if (audit.size() == 64) audit.removeFirst();
    audit.addLast(event);
    current = next;
    lastLoss = loss;
    lastOverlap = c.overlap;
    n = full = partial = fragments = hours = scans = shared = 0;
    db = infer = 0;
    overlap = work = 0;
    signatures.clear();
    distinct.clear();
    return Optional.of(event);
  }
}
