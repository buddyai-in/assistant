package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

class SqliteSubjectKeyStoreConformanceTest extends SubjectKeyStoreConformanceTest {

  private Path dir;
  private StorageRuntime runtime;

  @BeforeEach
  void setUp() throws Exception {
    dir = Files.createTempDirectory("buddyai-subjectkeys-");
    runtime =
        DataSourceFactory.open(
            StorageProfile.sqlite(dir.resolve("data").resolve("buddyai.db"), VecLibrary.locate()));
    new FlywayRunner(runtime.writeDataSource(), FlywayRunner.Dialect.SQLITE).migrate();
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
  SQLDialect jooqDialect() {
    return SQLDialect.SQLITE;
  }
}
