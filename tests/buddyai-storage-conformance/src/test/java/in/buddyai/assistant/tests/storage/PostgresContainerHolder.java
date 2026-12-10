package in.buddyai.assistant.tests.storage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Shared {@code pgvector/pgvector:pg17} container; hands out one fresh database per test. */
final class PostgresContainerHolder implements AutoCloseable {

  /**
   * Pinned by digest (XQ-P0-08): the tag is kept for readability, the digest of the multi-arch index
   * is what is pulled. To bump: {@code docker buildx imagetools inspect pgvector/pgvector:pg17},
   * review, and update the digest here (ADR-004 requires PostgreSQL 17, pgvector >= 0.8).
   */
  static final String IMAGE_NAME =
      "pgvector/pgvector:pg17@sha256:5b07d56d9dff59b4dcfa6bb385f1870c9c4a2f30389bab4444e8d361e0739061";

  static final DockerImageName IMAGE =
      DockerImageName.parse(IMAGE_NAME).asCompatibleSubstituteFor("postgres");

  private final PostgreSQLContainer postgres = new PostgreSQLContainer(IMAGE);
  private final AtomicInteger counter = new AtomicInteger();

  PostgresContainerHolder() {
    postgres.start();
  }

  /**
   * Starts the container, or aborts the test (skip) when Docker is unavailable, unless
   * {@code BUDDYAI_REQUIRE_POSTGRES=true}, which Linux CI sets so a missing daemon fails the build.
   */
  static PostgresContainerHolder startOrSkip() {
    if (!DockerClientFactory.instance().isDockerAvailable()) {
      if ("true".equals(System.getenv("BUDDYAI_REQUIRE_POSTGRES"))) {
        org.junit.jupiter.api.Assertions.fail(
            "BUDDYAI_REQUIRE_POSTGRES=true but Docker is not available");
      }
      org.junit.jupiter.api.Assumptions.abort("Docker not available: PostgreSQL tests skipped");
    }
    return new PostgresContainerHolder();
  }

  /** Creates an empty database and returns its JDBC URL. */
  String createDatabase() throws SQLException {
    String name = "conf" + counter.incrementAndGet();
    try (Connection c =
            DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Statement st = c.createStatement()) {
      st.execute("CREATE DATABASE " + name);
    }
    return "jdbc:postgresql://"
        + postgres.getHost()
        + ":"
        + postgres.getFirstMappedPort()
        + "/"
        + name;
  }

  /** Plain-text {@code pg_dump} of one database, run inside the container. */
  byte[] pgDump(String database) throws Exception {
    var result = postgres.execInContainer("pg_dump", "-U", postgres.getUsername(), "-d", database);
    if (result.getExitCode() != 0) {
      throw new IllegalStateException("pg_dump failed: " + result.getStderr());
    }
    return result.getStdout().getBytes(java.nio.charset.StandardCharsets.UTF_8);
  }

  String username() {
    return postgres.getUsername();
  }

  String password() {
    return postgres.getPassword();
  }

  @Override
  public void close() {
    postgres.stop();
  }
}
