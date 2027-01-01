package ai.chronos;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "PG_TEST", matches = "true")
class ApiTest {
  @Autowired MockMvc api;

  @Test
  @Transactional
  void contract() throws Exception {
    String data =
        """
        {"start":"2026-01-01T00:00:00Z","end":"2026-01-01T03:00:00Z","op":"AVG"}
        """;
    api.perform(get("/v3/api-docs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.paths['/api/query']").exists());
    api.perform(post("/api/cache/reset")).andExpect(status().isForbidden());
    api.perform(
            post("/api/query")
                .header("X-Chronos", "1")
                .contentType("application/json")
                .content(data.replace("03:00", "03:01")))
        .andExpect(status().isBadRequest());
    api.perform(
            post("/api/query")
                .header("X-Chronos", "1")
                .contentType("application/json")
                .content(" ".repeat(9000)))
        .andExpect(status().isPayloadTooLarge());
    for (String state : new String[] {"miss", "hit", "miss"}) {
      api.perform(
              post("/api/query")
                  .header("X-Chronos", "1")
                  .contentType("application/json")
                  .content(data))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.values.length()").value(3))
          .andExpect(jsonPath("$.trace.states[0]").value(state));
      if (state.equals("hit"))
        api.perform(post("/api/adjust?id=1&cents=987").header("X-Chronos", "1"))
            .andExpect(content().string("1"));
    }
  }
}
