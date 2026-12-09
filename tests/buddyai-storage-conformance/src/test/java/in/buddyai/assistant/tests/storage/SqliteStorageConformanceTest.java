package in.buddyai.assistant.tests.storage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** Runs the conformance tests on SQLite (WAL, FTS5, sqlite-vec). Runs on every OS. */
class SqliteStorageConformanceTest extends AbstractStorageConformanceTest {

  private SqliteFixture fixture;

  @BeforeEach
  void setUp() throws Exception {
    fixture = new SqliteFixture();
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

  @org.junit.jupiter.api.Test
  void fixtureUsesWalAndHasSqliteVecLoaded() throws Exception {
    org.assertj.core.api.Assertions.assertThat(fixture.describe())
        .startsWith("journal_mode=wal vec_version=v");
  }
}
