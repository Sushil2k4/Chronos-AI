package ai.chronos;

import ai.chronos.Source.Bucket;
import java.util.*;

final class Store {
  record Key(String signature, int hour, int length) {}

  record Entry(
      List<Bucket> rows,
      long born,
      long last,
      int hits,
      Double probability,
      double utility,
      double cost) {
    int bytes() {
      return 384 + 96 * rows.size();
    }
  }

  final LinkedHashMap<Key, Entry> items = new LinkedHashMap<>(16, .75f, true);
  final int capacity;
  long used, evictions, rejected;

  Store(int capacity) {
    if (capacity < 0) throw new IllegalArgumentException();
    this.capacity = capacity;
  }

  void remove(Key k) {
    used -= items.remove(k).bytes();
  }

  record Decision(
      Key incoming,
      Double probability,
      double utility,
      double multiplier,
      String action,
      Key victim,
      double threshold) {}

  final ArrayDeque<Decision> recent = new ArrayDeque<>();
  double bonus;

  void record(Decision d) {
    if (recent.size() >= 64) recent.removeFirst();
    recent.addLast(d);
  }

  double multiplier(Key key) {
    if (bonus == 0) return 1;
    int adjacent = 0;
    // containsKey does not reorder access-order LinkedHashMap.
    for (int delta = -1; delta <= 1; delta += 2)
      if (items.containsKey(new Key(key.signature, key.hour + delta, 1))) adjacent++;
    return 1 + bonus * adjacent;
  }

  void put(Key key, Entry entry, Engine.Policy policy, long tick) {
    boolean ranked =
        switch (policy) {
          case LRU, EXACT, NONE -> false;
          default -> true;
        };
    if (entry.bytes() > capacity) {
      rejected++;
      return;
    }
    if (items.containsKey(key)) remove(key);
    while (used + entry.bytes() > capacity) {
      var victim = items.firstEntry();
      if (ranked) {
        // Ranked objects are single buckets of equal weight. Age their last known utility.
        int left = policy == Engine.Policy.AI_ADMIT ? 1 : 16;
        double minimum = Double.POSITIVE_INFINITY;
        for (var choice : items.entrySet()) {
          double value = aged(choice.getValue(), tick) * multiplier(choice.getKey());
          if (value < minimum) {
            minimum = value;
            victim = choice;
          }
          if (--left == 0) break;
        }
        double boost = multiplier(key);
        boolean reject = policy != Engine.Policy.AI_EVICT && entry.utility() * boost < minimum;
        record(
            new Decision(
                key,
                entry.probability,
                entry.utility,
                boost,
                reject ? "BYPASS" : "REPLACE",
                victim.getKey(),
                minimum));
        if (reject) {
          rejected++;
          return;
        }
      }
      remove(victim.getKey());
      evictions++;
    }
    items.put(key, entry);
    used += entry.bytes();
  }

  static double aged(Entry e, long tick) {
    return e.utility() / (1 + (tick - e.last()) / 16.0);
  }

  void clear() {
    items.clear();
    recent.clear();
    used = 0;
  }
}
