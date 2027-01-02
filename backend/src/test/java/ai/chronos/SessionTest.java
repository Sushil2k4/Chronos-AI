package ai.chronos;

import static ai.chronos.EngineTest.q;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SessionTest {
  @Test
  void changingSelectorsAndWritesPreserveTruth() {
    var version = new AtomicLong();
    var random = new Random(879);
    var session =
        new Session(
            (req, a, b) ->
                Collections.nCopies(b - a, new Source.Bucket(1, version.get(), 0L, version.get())),
            480 * 24,
            o -> {
              if (o.query().first() % 17 == 0) throw new IllegalStateException();
              return Engine.Policy.values()[o.query().first() % Engine.Policy.values().length];
            });
    for (int i = 0; i < 10000; i++) {
      if (i % 91 == 0) session.mutate(version::incrementAndGet);
      var result = session.query(q(random.nextInt(680), 1 + random.nextInt(48)));
      assertTrue(result.rows().stream().allMatch(b -> b.sum() == version.get()));
      assertTrue(session.stats().used() <= 480 * 24);
    }
    assertTrue(session.failures() > 0);
    assertTrue(session.switches() > 5000);
  }
}
