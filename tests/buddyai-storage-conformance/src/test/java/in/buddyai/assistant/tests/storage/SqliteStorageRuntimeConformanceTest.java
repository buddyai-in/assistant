package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SqliteStorageRuntimeConformanceTest extends StorageRuntimeConformanceTest {

  private Path dir;
  private StorageRuntime runtime;

  @BeforeEach
  void setUp() throws Exception {
    dir = Files.createTempDirectory("buddyai-runtime-");
    runtime =
        DataSourceFactory.open(
            StorageProfile.sqlite(dir.resolve("data").resolve("buddyai.db"), VecLibrary.locate()));
  }

  @AfterEach
  void tearDown() throws Exception {
    runtime.close();
    try (Stream<Path> files = Files.walk(dir)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Override
  StorageRuntime runtime() {
    return runtime;
  }

  @Override
  void assertConnectionSettings(Connection c) throws SQLException {
    assertThat(scalar(c, "PRAGMA journal_mode")).isEqualTo("wal");
    assertThat(scalar(c, "PRAGMA synchronous")).isEqualTo("1"); // NORMAL
    assertThat(scalar(c, "PRAGMA foreign_keys")).isEqualTo("1");
    assertThat(scalar(c, "PRAGMA busy_timeout")).isEqualTo("5000");
    assertThat(scalar(c, "PRAGMA secure_delete")).isEqualTo("1");
  }

  @Override
  void assertVectorSupport(Connection c) throws SQLException {
    assertThat(scalar(c, "SELECT vec_version()")).startsWith("v");
  }

  @Test
  void readPoolHandsOutSeveralReadOnlyConnections() throws Exception {
    try (Connection a = runtime.readDataSource().getConnection();
        Connection b = runtime.readDataSource().getConnection()) {
      assertThat(a.isReadOnly()).isTrue();
      assertThat(b.isReadOnly()).isTrue();
      assertThat(scalar(a, "SELECT 1")).isEqualTo("1");
      assertThat(scalar(b, "SELECT 1")).isEqualTo("1");
    }
  }

  @Test
  void sqlCannotLoadFurtherExtensionsAfterVecIsLoaded() throws Exception {
    try (Connection c = runtime.writeDataSource().getConnection()) {
      assertThatThrownBy(() -> scalar(c, "SELECT load_extension('/nonexistent/evil.so')"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("not authorized");
    }
  }

  @Test
  void databaseFileAndParentDirectoryAreCreated() {
    assertThat(Files.isRegularFile(dir.resolve("data").resolve("buddyai.db"))).isTrue();
  }
}
