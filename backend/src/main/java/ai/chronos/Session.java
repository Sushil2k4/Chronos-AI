package ai.chronos;

import java.util.*;
import java.util.function.Function;

/** Single-stream embedded SDK. A selector sees completed measurements, never mutable cache data. */
public final class Session {
  public record Observation(Query query, Engine.Trace trace, Engine.Stats stats) {}

  private final Source source;
  private final int bytes;
  private final Function<Observation, Engine.Policy> selector;
  private Engine engine;
  private long switches, failures;
  private boolean executing;

  public Session(Source source, int bytes, Function<Observation, Engine.Policy> selector) {
    this.source = Objects.requireNonNull(source);
    this.selector = Objects.requireNonNull(selector);
    this.bytes = bytes;
    engine = new Engine(source, Engine.Policy.LRU, bytes, Planner.Mode.DP);
  }

  public synchronized Engine.Answer query(Query query) {
    if (executing) throw new IllegalStateException("Recursive session");
    executing = true;
    try {
      var answer = engine.query(query);
      Engine.Policy next;
      try {
        next =
            Objects.requireNonNull(
                selector.apply(new Observation(query, answer.metrics(), engine.stats())));
      } catch (RuntimeException failure) {
        failures++;
        next = Engine.Policy.LRU;
      }
      if (next != engine.policy) {
        engine = new Engine(source, next, bytes, Planner.Mode.DP);
        switches++;
      }
      return answer;
    } finally {
      executing = false;
    }
  }

  public synchronized void mutate(Runnable action) {
    if (executing) throw new IllegalStateException("Recursive session");
    executing = true;
    try {
      engine.mutate(action);
    } finally {
      executing = false;
    }
  }

  public synchronized Engine.Stats stats() {
    return engine.stats();
  }

  public synchronized long switches() {
    return switches;
  }

  public synchronized long failures() {
    return failures;
  }
}
