package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

class SqliteAuditAppendConformanceTest extends AuditAppendConformanceTest {

  private Path dir;
  private StorageRuntime runtime;

  @BeforeEach
  void setUp() throws Exception {
    dir = Files.createTempDirectory("buddyai-auditappend-");
    runtime =
        DataSourceFactory.open(
            StorageProfile.sqlite(dir.resolve("data").resolve("buddyai.db"), VecLibrary.locate()));
    new FlywayRunner(runtime.writeDataSource(), FlywayRunner.Dialect.SQLITE).migrate();
    openLog();
  }

  @AfterEach
  void tearDown() throws Exception {
    closeQueue();
    runtime.close();
    try (Stream<Path> files = Files.walk(dir)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @org.junit.jupiter.api.Test
  void aNormalDurabilityUnitIsRefusedAndNothingIsWritten() throws Exception {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                queue.submit(
                    in.buddyai.assistant.core.storage.Durability.NORMAL,
                    tx -> log.append(tx, entry("{\"a\":1}"))))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("FULL");
    org.assertj.core.api.Assertions.assertThat(rows()).isEmpty();
    org.assertj.core.api.Assertions.assertThat(head()).containsExactly("0", GENESIS);
  }

  @Override
  StorageRuntime runtime() {
    return runtime;
  }

  @Override
  SQLDialect jooqDialect() {
    return SQLDialect.SQLITE;
  }

  /** The database file and its -wal / -shm, read while the connections are still open. */
  @Override
  byte[] rawDatabaseBytes() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    List<Path> files;
    try (Stream<Path> s = Files.walk(dir)) {
      files = s.filter(Files::isRegularFile).toList();
    }
    for (Path p : files) {
      out.write(Files.readAllBytes(p));
    }
    return out.toByteArray();
  }
}
