package in.buddyai.assistant.tests.storage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Shared {@code pgvector/pgvector:pg17} container; hands out one fresh database per test. */
final class PostgresContainerHolder implements AutoCloseable {

  static final DockerImageName IMAGE =
      DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres");

  private final PostgreSQLContainer postgres = new PostgreSQLContainer(IMAGE);
  private final AtomicInteger counter = new AtomicInteger();

  PostgresContainerHolder() {
    postgres.start();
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
