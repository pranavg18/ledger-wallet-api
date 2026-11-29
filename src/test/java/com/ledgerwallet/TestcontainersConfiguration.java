package com.ledgerwallet;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Starts a fresh, throwaway PostgreSQL container for integration tests (TQ-5, NFR-DB-3); nothing
 * touches a developer's database.
 *
 * <p>The container runs the same role script as local Compose, so tests see the real role boundary
 * of ADR-0008 §2: Flyway migrates as {@value #OWNER_ROLE}, which owns the tables, and the
 * application connects as {@value #APP_ROLE}, which owns nothing. Connecting as the container's
 * superuser instead would let tests pass even if FR-4.1 were broken.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

  /** Role that owns the schema and runs Flyway. Its password equals its name (dev value). */
  public static final String OWNER_ROLE = "ledger_owner";

  /** Role the application connects as. Its password equals its name (dev value). */
  public static final String APP_ROLE = "ledger_app";

  @Bean
  PostgreSQLContainer postgresContainer() {
    return new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
        .withCopyFileToContainer(
            MountableFile.forHostPath("docker/postgres-init/01-create-roles.sql"),
            "/docker-entrypoint-initdb.d/01-create-roles.sql");
  }

  @Bean
  DynamicPropertyRegistrar databaseRoles(PostgreSQLContainer postgres) {
    return registry -> {
      registry.add("spring.datasource.url", postgres::getJdbcUrl);
      registry.add("spring.datasource.username", () -> APP_ROLE);
      registry.add("spring.datasource.password", () -> APP_ROLE);
      registry.add("spring.flyway.url", postgres::getJdbcUrl);
      registry.add("spring.flyway.user", () -> OWNER_ROLE);
      registry.add("spring.flyway.password", () -> OWNER_ROLE);
    };
  }
}
