package ai.chronos;

import ai.chronos.Engine.Policy;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class Api {
  final JdbcTemplate db;
  final Source source;
  volatile Engine engine;
  final java.util.concurrent.locks.ReentrantReadWriteLock lifecycle =
      new java.util.concurrent.locks.ReentrantReadWriteLock(true);
  final java.util.concurrent.Semaphore trial = new java.util.concurrent.Semaphore(1);

  Api(JdbcTemplate db) {
    this.db = db;
    source = Source.postgres(db);
    engine = new Engine(source, Policy.LRU, 480 * 96);
  }

  @PostMapping("/query")
  public Object query(@RequestBody Query q) {
    Engine.Answer a;
    var lease = lifecycle.readLock();
    lease.lock();
    try {
      a = engine.query(q);
    } finally {
      lease.unlock();
    }
    return Map.of("trace", a, "values", a.rows().stream().map(b -> b.value(q.op())).toList());
  }

  @GetMapping("/cache/stats")
  public Engine.Stats stats() {
    return engine.stats();
  }

  @GetMapping("/cache/entries")
  public synchronized Object entries() {
    synchronized (engine) {
      return engine.store.items.entrySet().stream()
          .limit(256)
          .map(e -> Map.of("key", e.getKey(), "entry", e.getValue()))
          .toList();
    }
  }

  @GetMapping("/diagnostics")
  public Object diagnostics() {
    var current = engine;
    synchronized (current) {
      return Map.of(
          "drift",
          current.drift.snapshot(),
          "load",
          current.load(),
          "planner",
          current.mode,
          "decisions",
          List.copyOf(current.store.recent),
          "model",
          switch (current.policy) {
            case FOREST -> Forest.LIVE == null ? "COST fallback" : "forest-1";
            case AI, AI_NEIGHBOR, AI_ADMIT, AI_EVICT ->
                current.model == null ? "COST fallback" : "reuse-1";
            default -> "deterministic";
          });
    }
  }

  @GetMapping("/load")
  public Object load() {
    return engine.load();
  }

  @GetMapping("/cache/decisions")
  public synchronized Object decisions() {
    synchronized (engine) {
      return List.copyOf(engine.store.recent);
    }
  }

  @GetMapping("/workloads")
  public Bench.Workload[] workloads() {
    return Bench.Workload.values();
  }

  @PostMapping("/benchmarks/run")
  public Object run(@RequestBody Bench.Config config, @RequestParam List<Policy> policies)
      throws Exception {
    if (config.workload() == null
        || config.hours() < 1
        || config.hours() > 1024
        || config.workers() < 1
        || config.workers() > 4
        || config.requests() < 1
        || config.requests() > (config.simulation() ? 5000 : 150)
        || policies.isEmpty()
        || policies.size() > 5
        || policies.contains(null)) throw new IllegalArgumentException();
    if (!trial.tryAcquire()) throw new java.util.concurrent.RejectedExecutionException();
    try {
      synchronized (this) {
        return Bench.run(source, config, policies);
      }
    } finally {
      trial.release();
    }
  }

  @GetMapping("/model/info")
  public Object info() {
    return Predictor.LIVE == null ? Map.of("status", "fallback") : Predictor.LIVE.info;
  }

  @GetMapping("/policies")
  public Policy[] policies() {
    return Policy.values();
  }

  @PostMapping("/policies/select")
  public synchronized void select(
      @RequestParam Policy policy,
      @RequestParam(defaultValue = "96") int hours,
      @RequestParam(defaultValue = "LEGACY") Planner.Mode planner) {
    if (hours < 1 || hours > 4096) throw new IllegalArgumentException();
    var exclusive = lifecycle.writeLock();
    exclusive.lock();
    try {
      engine = new Engine(source, policy, 480 * hours, planner);
    } finally {
      exclusive.unlock();
    }
  }

  @PostMapping("/cache/reset")
  public synchronized void reset() {
    engine.mutate(() -> {});
  }

  @PostMapping("/adjust")
  public synchronized int adjust(@RequestParam long id, @RequestParam int cents) {
    if (id < 1 || cents < 1 || cents > 100000) throw new IllegalArgumentException();
    int[] changed = {0};
    engine.mutate(() -> changed[0] = db.update("update sales set cents=? where id=?", cents, id));
    return changed[0];
  }

  @ExceptionHandler({
    java.util.concurrent.RejectedExecutionException.class,
    java.util.concurrent.CancellationException.class
  })
  public ResponseEntity<?> overloaded() {
    return ResponseEntity.status(503).body(Map.of("error", "Engine busy or timed out"));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<?> invalid() {
    return ResponseEntity.badRequest()
        .body(
            Map.of(
                "error", "Check January 2026 UTC hour boundaries, filters and parameter limits"));
  }
}
