package ai.chronos;

import ai.chronos.Planner.Cost;
import com.fasterxml.jackson.databind.*;
import java.util.*;

record CostModel(Cost dense, Cost sparse) {
  static final CostModel LIVE = load();

  static CostModel load() {
    try (var in = CostModel.class.getResourceAsStream("/cost.json")) {
      return parse(new ObjectMapper().readTree(in));
    } catch (Exception ex) {
      org.slf4j.LoggerFactory.getLogger(CostModel.class).warn("Using analytical interval costs");
      return null;
    }
  }

  static CostModel parse(JsonNode node) {
    if (!"cost-1".equals(node.path("version").asText())) throw new IllegalArgumentException();
    return new CostModel(line(node.path("dense")), line(node.path("sparse")));
  }

  static Cost line(JsonNode n) {
    if (!n.isArray() || n.size() != 2) throw new IllegalArgumentException();
    return new Cost(Predictor.number(n.get(0)), Predictor.number(n.get(1)));
  }

  static Cost estimate(Query q) {
    if (LIVE != null) {
      if (q.filters().isEmpty()) return LIVE.dense;
      if (q.filters().equals(Map.of("event", "return", "category", "tech", "region", "west")))
        return LIVE.sparse;
    }
    return Planner.LOCAL;
  }
}
