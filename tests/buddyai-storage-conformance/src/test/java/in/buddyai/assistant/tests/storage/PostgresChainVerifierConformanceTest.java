package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.Statement;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

/** Skipped without Docker unless BUDDYAI_REQUIRE_POSTGRES=true. */
class PostgresChainVerifierConformanceTest extends ChainVerifierConformanceTest {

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
    String url = container.createDatabase();
    runtime =
        DataSourceFactory.open(
            new StorageProfile.PostgreSql(url, container.username(), container.password(), 12));
    new FlywayRunner(runtime.writeDataSource(), FlywayRunner.Dialect.POSTGRESQL).migrate();
    openLog();
  }

  @AfterEach
  void tearDown() {
    closeQueue();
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

  @Override
  void dropAppendOnlyProtections(Connection c) throws Exception {
    try (Statement st = c.createStatement()) {
      st.execute("ALTER TABLE audit_events DISABLE TRIGGER USER");
      st.execute("ALTER TABLE audit_chain_head DISABLE TRIGGER USER");
    }
  }
}
