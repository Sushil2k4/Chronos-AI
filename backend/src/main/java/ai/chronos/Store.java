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

  void put(Key key, Entry entry, boolean ranked, long tick) {
    if (entry.bytes() > capacity) {
      rejected++;
      return;
    }
    if (items.containsKey(key)) remove(key);
    while (used + entry.bytes() > capacity) {
      var victim = items.firstEntry();
      if (ranked) {
        // Ranked objects are single buckets of equal weight. Age their last known utility.
        int left = 16;
        for (var choice : items.entrySet()) {
          if (aged(choice.getValue(), tick) < aged(victim.getValue(), tick)) victim = choice;
          if (--left == 0) break;
        }
        if (entry.utility() < aged(victim.getValue(), tick)) {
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
    used = 0;
  }
}
