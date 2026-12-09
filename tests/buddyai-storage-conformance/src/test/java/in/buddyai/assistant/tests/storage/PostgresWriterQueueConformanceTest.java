package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;

/** Skipped without Docker unless BUDDYAI_REQUIRE_POSTGRES=true. */
class PostgresWriterQueueConformanceTest extends WriterQueueConformanceTest {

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

  @Override
  StorageRuntime runtime() {
    if (runtime == null) {
      try {
        runtime =
            DataSourceFactory.open(
                new StorageProfile.PostgreSql(
                    container.createDatabase(), container.username(), container.password(), 4));
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }
    return runtime;
  }

  @AfterEach
  void tearDown() {
    queue.close();
    runtime.close();
  }
}
