package in.buddyai.assistant.core.audit.schema;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** One PostgreSQL container per test JVM; hands out a fresh empty database per call. */
final class PostgresContainerHolder {

  /** Same pinned image as tests/buddyai-storage-conformance (ADR-004: PostgreSQL 17). */
  static final String IMAGE_NAME =
      "pgvector/pgvector:pg17@sha256:5b07d56d9dff59b4dcfa6bb385f1870c9c4a2f30389bab4444e8d361e0739061";

  private static PostgreSQLContainer postgres;
  private static final AtomicInteger COUNTER = new AtomicInteger();

  private PostgresContainerHolder() {}

  /** Starts the container, or skips the test when Docker is missing unless BUDDYAI_REQUIRE_POSTGRES=true. */
  static synchronized void startOrSkip() {
    if (postgres != null) {
      return;
    }
    if (!DockerClientFactory.instance().isDockerAvailable()) {
      if ("true".equals(System.getenv("BUDDYAI_REQUIRE_POSTGRES"))) {
        org.junit.jupiter.api.Assertions.fail("BUDDYAI_REQUIRE_POSTGRES=true but Docker is not available");
      }
      org.junit.jupiter.api.Assumptions.abort("Docker not available: PostgreSQL tests skipped");
    }
    postgres =
        new PostgreSQLContainer(DockerImageName.parse(IMAGE_NAME).asCompatibleSubstituteFor("postgres"));
    postgres.start();
  }

  static synchronized String createDatabase() throws SQLException {
    String name = "audit" + COUNTER.incrementAndGet();
    try (Connection c =
            DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Statement st = c.createStatement()) {
      st.execute("CREATE DATABASE " + name);
    }
    return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getFirstMappedPort() + "/" + name;
  }

  static String username() {
    return postgres.getUsername();
  }

  static String password() {
    return postgres.getPassword();
  }
}
