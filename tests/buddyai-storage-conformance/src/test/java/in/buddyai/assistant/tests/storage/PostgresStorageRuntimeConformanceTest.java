package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

/** Skipped without Docker unless BUDDYAI_REQUIRE_POSTGRES=true (same rule as the other PG tests). */
class PostgresStorageRuntimeConformanceTest extends StorageRuntimeConformanceTest {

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
  void assertConnectionSettings(Connection c) throws SQLException {
    assertThat(scalar(c, "SHOW transaction_isolation")).isEqualTo("read committed");
    assertThat(scalar(c, "SHOW synchronous_commit")).isEqualTo("on");
  }

  @Override
  void assertVectorSupport(Connection c) throws SQLException {
    String version =
        scalar(c, "SELECT default_version FROM pg_available_extensions WHERE name = 'vector'");
    assertThat(version).isNotNull();
    String[] parts = version.split("\\.");
    assertThat(Integer.parseInt(parts[0]) > 0 || Integer.parseInt(parts[1]) >= 8).isTrue();
  }
}
