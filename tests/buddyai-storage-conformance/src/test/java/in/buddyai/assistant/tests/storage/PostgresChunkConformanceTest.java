package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Skipped without Docker unless BUDDYAI_REQUIRE_POSTGRES=true. */
class PostgresChunkConformanceTest extends ChunkConformanceTest {

  private static PostgresContainerHolder container;
  private StorageRuntime runtime;

  @BeforeAll
  static void startContainer() {
    container = PostgresContainerHolder.startOrSkip();
  }

  @AfterAll
  static void stopContainer() {
    if (container != null) {
      container.close();
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    runtime =
        DataSourceFactory.open(
            new StorageProfile.PostgreSql(
                container.createDatabase(), container.username(), container.password(), 4));
    new FlywayRunner(runtime.writeDataSource(), FlywayRunner.Dialect.POSTGRESQL).migrate();
  }

  @AfterEach
  void tearDown() {
    if (runtime != null) {
      runtime.close();
    }
  }

  @Override
  StorageRuntime runtime() {
    return runtime;
  }

  @Override
  SQLDialect jooqDialect() {
    return SQLDialect.POSTGRES;
  }

  @Test
  void memoryMigrationCreatesThePgvectorExtension() throws Exception {
    try (Connection c = runtime.writeDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery("SELECT COUNT(*) FROM pg_extension WHERE extname = 'vector'")) {
      rs.next();
      assertThat(rs.getLong(1)).isEqualTo(1);
    }
  }
}
