package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** CP-P1-05 follow-up: Pi-friendly pools keep one idle connection, not the whole pool. */
class PgPoolSizingTest {

  private static PostgresContainerHolder container;

  @BeforeAll
  static void start() {
    container = PostgresContainerHolder.startOrSkip();
  }

  @AfterAll
  static void stop() {
    if (container != null) {
      container.close();
    }
  }

  @Test
  void bothPoolsKeepMinimumIdleOfOne() throws Exception {
    try (StorageRuntime rt =
        DataSourceFactory.open(
            new StorageProfile.PostgreSql(
                container.createDatabase(), container.username(), container.password(), 4))) {
      assertThat(((HikariDataSource) rt.writeDataSource()).getMinimumIdle()).isEqualTo(1);
      assertThat(((HikariDataSource) rt.readDataSource()).getMinimumIdle()).isEqualTo(1);
      assertThat(((HikariDataSource) rt.writeDataSource()).getMaximumPoolSize()).isEqualTo(4);
    }
  }

  @Test
  void serverErrorDetailIsNotLoggedOnEitherPool() throws Exception {
    try (StorageRuntime rt =
        DataSourceFactory.open(
            new StorageProfile.PostgreSql(
                container.createDatabase(), container.username(), container.password(), 2))) {
      for (var ds : new HikariDataSource[] {(HikariDataSource) rt.writeDataSource(), (HikariDataSource) rt.readDataSource()}) {
        assertThat(ds.getDataSourceProperties().getProperty("logServerErrorDetail")).isEqualTo("false");
      }
    }
  }
}
