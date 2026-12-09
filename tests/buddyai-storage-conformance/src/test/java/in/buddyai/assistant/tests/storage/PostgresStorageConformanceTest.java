package in.buddyai.assistant.tests.storage;

import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.testcontainers.DockerClientFactory;

/**
 * Runs the conformance tests on PostgreSQL 17 + pgvector via Testcontainers. Skipped when Docker is
 * unavailable (macOS/Windows CI runners), unless {@code BUDDYAI_REQUIRE_POSTGRES=true}, which the
 * Linux CI jobs set so a missing Docker daemon fails the build instead of silently skipping.
 */
class PostgresStorageConformanceTest extends AbstractStorageConformanceTest {

  private static PostgresContainerHolder container;
  private PostgresFixture fixture;

  @BeforeAll
  static void startContainer() {
    boolean docker = DockerClientFactory.instance().isDockerAvailable();
    if (!docker) {
      if ("true".equals(System.getenv("BUDDYAI_REQUIRE_POSTGRES"))) {
        fail("BUDDYAI_REQUIRE_POSTGRES=true but Docker is not available");
      }
      Assumptions.abort("Docker not available: PostgreSQL conformance skipped");
    }
    container = new PostgresContainerHolder();
  }

  @AfterAll
  static void stopContainer() {
    if (container != null) {
      container.close();
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    // A fresh database per test keeps tests independent while sharing one container.
    fixture =
        new PostgresFixture(container.createDatabase(), container.username(), container.password());
    fixture.migrate();
  }

  @AfterEach
  void tearDown() throws Exception {
    if (fixture != null) {
      fixture.close();
    }
  }

  @Override
  StorageFixture fixture() {
    return fixture;
  }
}
