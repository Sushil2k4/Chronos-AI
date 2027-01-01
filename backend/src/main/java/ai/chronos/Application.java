package ai.chronos;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@RestController
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @org.springframework.beans.factory.annotation.Autowired JdbcTemplate db;

    @GetMapping("/api/health")
    public boolean health() {
        return db.queryForObject("select exists(select 1 from sales)", Boolean.class);
    }
}
