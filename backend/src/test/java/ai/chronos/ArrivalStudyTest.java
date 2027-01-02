package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;

@SpringBootTest(
    properties = {
      "spring.datasource.hikari.maximum-pool-size=4",
      "spring.datasource.hikari.connection-timeout=3000"
    })
@EnabledIfEnvironmentVariable(named = "ARRIVALS", matches = "true")
class ArrivalStudyTest {
  @Autowired HikariDataSource pool;

  static final boolean spaced = Boolean.parseBoolean(System.getenv("SPACED"));

  enum Mode {
    DIRECT,
    EXACT,
    EDGE,
    FIXED,
    ADAPTIVE,
    BUCKET
  }

  enum Case {
    SYNC,
    STAGGER,
    UNIFORM,
    POISSON,
    BURST,
    MIXED,
    SAME,
    DISJOINT,
    WARM,
    HALF,
    PRESSURE,
    WRITE,
    WARM_STAGGER,
    HALF_STAGGER
  }

  record Sample(long latency, long queue, boolean rejected, boolean timeout) {}

  static Query query(Case c, int start, int i) {
    int offset =
        switch (c) {
          case SAME -> 0;
          case DISJOINT -> i * 16;
          default -> i;
        };
    Query ref = q(start + offset, 16);
    return c == Case.MIXED && i % 2 == 1
        ? new Query(ref.start(), ref.end(), ref.op(), Map.of("category", "tech"))
        : ref;
  }

  static long delay(Case c, int i, Random r, long previous) {
    return switch (c) {
      case STAGGER, HALF_STAGGER, WARM_STAGGER -> i * (spaced ? 20_000_000L : 1_000_000L);
      case UNIFORM -> r.nextLong(8_000_000);
      case POISSON -> previous + (long) (-Math.log1p(-r.nextDouble()) * 800_000);
      case BURST -> i / 4 * 4_000_000L;
      default -> 0;
    };
  }

  static class Meter implements Source {
    final Source pg;
    final LongAdder calls = new LongAdder(), hours = new LongAdder(), work = new LongAdder();
    final Set<String> distinct = ConcurrentHashMap.newKeySet();

    Meter(Source pg) {
      this.pg = pg;
    }

    public List<Bucket> fetch(Query q, int a, int b) {
      calls.increment();
      hours.add(b - a);
      String id = q.identity();
      for (int h = a; h < b; h++) distinct.add(id + ":" + h);
      long start = System.nanoTime();
      try {
        return pg.fetch(q, a, b);
      } finally {
        work.add(System.nanoTime() - start);
      }
    }
  }

  @Test
  @Timeout(900)
  void run() throws Exception {
    var mapper = new ObjectMapper();
    var db = new JdbcTemplate(pool);
    db.setQueryTimeout(10);
    Source pg = Source.postgres(db);
    var truth = new HashMap<String, List<Source.Bucket>>();
    for (int i = 0; i < 2; i++) {
      Query sig = query(Case.MIXED, 0, i);
      truth.put(sig.identity(), pg.fetch(sig, 0, 744));
    }
    try (var out =
            Files.newBufferedWriter(
                Path.of(spaced ? "target/spaced.ndjson" : "target/arrivals.ndjson"));
        var exec = Executors.newFixedThreadPool(33)) {
      for (int seed : new int[] {811, 812}) {
        var modes = new ArrayList<>(List.of(Mode.values()));
        if (seed % 2 == 0) Collections.reverse(modes);
        for (Case c : Case.values())
          for (int w : new int[] {1, 2, 4, 8, 16, 32}) {
            if (w == 1 && c != Case.SYNC && c != Case.WARM) continue;
            for (Mode m : modes) {
              if (spaced
                  && (w != 8
                      || (c != Case.STAGGER && c != Case.HALF_STAGGER)
                      || (m != Mode.EXACT && m != Mode.EDGE))) continue;
              if (m != Mode.EDGE
                  && m != Mode.EXACT
                  && (w != 8
                      || !Set.of(Case.SYNC, Case.STAGGER, Case.DISJOINT, Case.SAME, Case.HALF)
                          .contains(c))) continue;
              var r = new Random(seed);
              List<Sample> samples = new ArrayList<>();
              long calls = 0,
                  hours = 0,
                  extra = 0,
                  joined = 0,
                  edgeWait = 0,
                  gate = 0,
                  wall = 0,
                  reserve = 0,
                  jdbc = 0,
                  writes = 0;
              var acquire = new LongAdder();
              var peak = new AtomicInteger();
              var measured =
                  new JdbcTemplate(
                      new DelegatingDataSource(pool) {
                        @Override
                        public Connection getConnection() throws SQLException {
                          long start = System.nanoTime();
                          var connection = super.getConnection();
                          acquire.add(System.nanoTime() - start);
                          peak.accumulateAndGet(
                              pool.getHikariPoolMXBean().getActiveConnections(), Math::max);
                          return connection;
                        }
                      });
              measured.setQueryTimeout(10);
              for (int wave = 0; wave < 32 / w; wave++) {
                int base = r.nextInt(220);
                Meter meter = new Meter(Source.postgres(measured));
                var edges = new OverlapSource(meter);
                var window = new WindowSource(meter, m == Mode.ADAPTIVE);
                Source source =
                    switch (m) {
                      case EDGE -> edges;
                      case FIXED, ADAPTIVE -> window;
                      case BUCKET ->
                          (query, a, b) -> {
                            var rows = new ArrayList<Source.Bucket>();
                            for (int h = a; h < b; h++) rows.addAll(edges.fetch(query, h, h + 1));
                            return List.copyOf(rows);
                          };
                      default -> meter;
                    };
                int slots =
                    switch (c) {
                      case PRESSURE -> 8;
                      case WARM, HALF, WARM_STAGGER, HALF_STAGGER, WRITE -> 128;
                      default -> 0;
                    };
                var engine = new Engine(source, Engine.Policy.LRU, slots * 480);
                int warm =
                    switch (c) {
                      case WARM, WARM_STAGGER, WRITE -> w + 15;
                      case HALF, HALF_STAGGER -> (w + 15) / 2;
                      default -> 0;
                    };
                if (warm > 0) {
                  long prior = acquire.sum();
                  engine.query(q(base, warm));
                  meter.calls.reset();
                  meter.hours.reset();
                  meter.work.reset();
                  meter.distinct.clear();
                  acquire.add(prior - acquire.sum());
                }
                long warmGate = engine.load().waitNs(),
                    warmWait = window.waited.sum(),
                    warmReserve = edges.stats().reservationNs();
                var barrier = new CyclicBarrier(w + (c == Case.WRITE ? 2 : 1));
                var start = new AtomicLong();
                List<Future<Sample>> jobs = new ArrayList<>();
                long lag = 0;
                for (int i = 0; i < w; i++) {
                  Query req = query(c, base, i);
                  long offset = lag = delay(c, i, r, lag);
                  jobs.add(
                      exec.submit(
                          () -> {
                            barrier.await(5, TimeUnit.SECONDS);
                            long due = start.get() + offset, left;
                            while ((left = due - System.nanoTime()) > 0)
                              LockSupport.parkNanos(left);
                            long now = System.nanoTime();
                            try {
                              var result = engine.query(req, m != Mode.DIRECT);
                              long latency = System.nanoTime() - now;
                              assertEquals(
                                  truth.get(req.identity()).subList(req.first(), req.first() + 16),
                                  result.rows());
                              return new Sample(latency, now - due, false, false);
                            } catch (RejectedExecutionException ex) {
                              return new Sample(
                                  System.nanoTime() - now,
                                  now - due,
                                  true,
                                  ex.getCause() instanceof TimeoutException);
                            }
                          }));
                }
                Future<?> write =
                    c == Case.WRITE
                        ? exec.submit(
                            () -> {
                              barrier.await(5, TimeUnit.SECONDS);
                              engine.mutate(
                                  () -> db.update("update sales set cents=cents where false"));
                              return null;
                            })
                        : null;
                start.set(System.nanoTime());
                barrier.await(5, TimeUnit.SECONDS);
                for (var job : jobs) samples.add(job.get(40, TimeUnit.SECONDS));
                if (write != null) {
                  write.get(40, TimeUnit.SECONDS);
                  writes++;
                }
                wall += System.nanoTime() - start.get();
                assertEquals(0, engine.load().active());
                assertEquals(0, window.pending());
                assertEquals(0, edges.stats().pending());
                calls += meter.calls.sum();
                hours += meter.hours.sum();
                extra += meter.hours.sum() - meter.distinct.size();
                jdbc += meter.work.sum();
                joined +=
                    engine.load().shared() + window.joined.sum() + edges.stats().participants();
                gate += engine.load().waitNs() - warmGate;
                reserve += edges.stats().reservationNs() - warmReserve;
                edgeWait += window.waited.sum() - warmWait + edges.stats().waitNs();
              }
              long[] lat = samples.stream().mapToLong(Sample::latency).sorted().toArray();
              long errors = samples.stream().filter(Sample::rejected).count();
              if (w <= 16) assertEquals(0, errors);
              var runtime = Runtime.getRuntime();
              record Trial(
                  int seed,
                  Case scenario,
                  int workers,
                  Mode mode,
                  long calls,
                  long hours,
                  long redundant,
                  long joins,
                  long reserveNs,
                  long waitNs,
                  long gateNs,
                  long jdbcNs,
                  long acquireNs,
                  int poolPeak,
                  long writes,
                  long rejected,
                  long timeout,
                  long verified,
                  double p50,
                  double p95,
                  double p99,
                  double queue95,
                  double rate,
                  long heap) {}
              out.write(
                  mapper.writeValueAsString(
                          new Trial(
                              seed,
                              c,
                              w,
                              m,
                              calls,
                              hours,
                              extra,
                              joined,
                              reserve,
                              edgeWait,
                              gate,
                              jdbc,
                              acquire.sum(),
                              peak.get(),
                              writes,
                              errors,
                              samples.stream().filter(Sample::timeout).count(),
                              32 - errors,
                              Bench.percentile(lat, .5),
                              Bench.percentile(lat, .95),
                              Bench.percentile(lat, .99),
                              Bench.percentile(
                                  samples.stream().mapToLong(Sample::queue).sorted().toArray(),
                                  .95),
                              (32 - errors) * 1e9 / wall,
                              runtime.totalMemory() - runtime.freeMemory()))
                      + "\n");
              out.flush();
            }
          }
      }
    }
  }
}
