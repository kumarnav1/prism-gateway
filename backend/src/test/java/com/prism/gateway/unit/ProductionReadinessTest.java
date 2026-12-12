package com.prism.gateway.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.prism.gateway.config.DatabaseUrl;
import com.prism.gateway.config.DatabaseUrl.JdbcSettings;
import com.prism.gateway.config.ProductionGuard;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProductionReadinessTest {

  // ---------------- DatabaseUrl ----------------

  @Test
  void neonConnectionStringBecomesJdbc() {
    JdbcSettings s = DatabaseUrl.parse(
        "postgresql://neondb_owner:p%40ss:w0rd@ep-cool-name-123456.ap-southeast-1.aws.neon.tech/neondb?sslmode=require&channel_binding=require")
        .orElseThrow();
    assertThat(s.url()).isEqualTo(
        "jdbc:postgresql://ep-cool-name-123456.ap-southeast-1.aws.neon.tech/neondb?sslmode=require&channelBinding=require");
    assertThat(s.username()).isEqualTo("neondb_owner");
    assertThat(s.password()).isEqualTo("p@ss:w0rd"); // url-decoded, ':' inside the password preserved
  }

  @Test
  void psqlWrapperAndQuotesAreTolerated() {
    JdbcSettings s = DatabaseUrl.parse("psql 'postgres://u:p@host:5433/db?sslmode=require'").orElseThrow();
    assertThat(s.url()).isEqualTo("jdbc:postgresql://host:5433/db?sslmode=require");
    assertThat(s.username()).isEqualTo("u");
  }

  @Test
  void jdbcUrlPassesThroughAndOtherValuesAreIgnored() {
    assertThat(DatabaseUrl.parse("jdbc:postgresql://localhost:5432/prism").orElseThrow().url())
        .isEqualTo("jdbc:postgresql://localhost:5432/prism");
    assertThat(DatabaseUrl.parse(null)).isEmpty();
    assertThat(DatabaseUrl.parse("  ")).isEmpty();
    assertThat(DatabaseUrl.parse("mysql://x/y")).isEmpty();
  }

  // ---------------- ProductionGuard ----------------

  static Map<String, String> renderEnv() {
    Map<String, String> env = new HashMap<>();
    env.put("RENDER", "true");
    env.put("ADMIN_TOKEN", "k3J9xQ2mP7vR4tY8wZ1aB5cD6eF0gH");
    env.put("CORS_ORIGINS", "https://prism-gateway.netlify.app");
    env.put("DATABASE_URL", "postgresql://u:p@h/db?sslmode=require");
    return env;
  }

  @Test
  void localDevelopmentIsNeverBlocked() {
    assertThat(ProductionGuard.problems(Map.of())).isEmpty();
  }

  @Test
  void correctRenderConfigurationStarts() {
    assertThat(ProductionGuard.problems(renderEnv())).isEmpty();
  }

  @Test
  void defaultMissingOrShortAdminTokenIsRefused() {
    Map<String, String> env = renderEnv();
    env.put("ADMIN_TOKEN", ProductionGuard.DEV_ADMIN_TOKEN);
    assertThat(ProductionGuard.problems(env)).anyMatch(p -> p.contains("development default"));
    env.put("ADMIN_TOKEN", "short");
    assertThat(ProductionGuard.problems(env)).anyMatch(p -> p.contains("shorter"));
    env.remove("ADMIN_TOKEN");
    assertThat(ProductionGuard.problems(env)).anyMatch(p -> p.contains("ADMIN_TOKEN is not set"));
  }

  @Test
  void corsMustPointAtTheHostedConsole() {
    Map<String, String> env = renderEnv();
    env.put("CORS_ORIGINS", "http://localhost:4200");
    assertThat(ProductionGuard.problems(env)).anyMatch(p -> p.contains("only lists localhost"));
    env.remove("CORS_ORIGINS");
    assertThat(ProductionGuard.problems(env)).anyMatch(p -> p.contains("CORS_ORIGINS is not set"));
    env.put("CORS_ORIGINS", "https://prism-gateway.netlify.app,http://localhost:4200");
    assertThat(ProductionGuard.problems(env)).isEmpty();
  }

  @Test
  void databaseUrlIsRequiredAndExplicitFlagAlsoCounts() {
    Map<String, String> env = renderEnv();
    env.remove("RENDER");
    env.put("PRISM_PRODUCTION", "true");
    env.remove("DATABASE_URL");
    assertThat(ProductionGuard.problems(env)).anyMatch(p -> p.contains("DATABASE_URL"));
  }
}
