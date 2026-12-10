package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

/** Skipped without Docker unless BUDDYAI_REQUIRE_POSTGRES=true. */
class PostgresAuditAppendConformanceTest extends AuditAppendConformanceTest {

  private static PostgresContainerHolder container;
  private StorageRuntime runtime;
  private String dbName;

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
    dbName = url.substring(url.lastIndexOf('/') + 1);
    runtime =
        DataSourceFactory.open(
            new StorageProfile.PostgreSql(url, container.username(), container.password(), 12));
    new FlywayRunner(runtime.writeDataSource(), FlywayRunner.Dialect.POSTGRESQL).migrate();
    openLog();
  }

  @AfterEach
  void tearDown() {
    if (queue != null) {
      closeQueue();
    }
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
  byte[] rawDatabaseBytes() throws Exception {
    return container.pgDump(dbName);
  }
}
