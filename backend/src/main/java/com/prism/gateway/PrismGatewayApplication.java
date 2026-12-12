package com.prism.gateway;

import com.prism.gateway.cli.CliModes;
import com.prism.gateway.config.DatabaseUrl;
import com.prism.gateway.config.ProductionGuard;
import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class PrismGatewayApplication {

  public static void main(String[] args) {
    // Offline CLI modes (routing eval, cache calibration, precompute) run without Spring / database.
    if (CliModes.tryRun(args)) {
      return;
    }
    List<String> problems = ProductionGuard.problems(System.getenv());
    if (!problems.isEmpty()) {
      System.err.println("\n[prism] Refusing to start in production:");
      problems.forEach(p -> System.err.println("  - " + p));
      System.err.println();
      System.exit(1);
    }
    DatabaseUrl.parse(System.getenv("DATABASE_URL")).ifPresent(db -> {
      System.setProperty("spring.datasource.url", db.url());
      if (db.username() != null) {
        System.setProperty("spring.datasource.username", db.username());
      }
      if (db.password() != null) {
        System.setProperty("spring.datasource.password", db.password());
      }
    });
    SpringApplication.run(PrismGatewayApplication.class, args);
  }
}
