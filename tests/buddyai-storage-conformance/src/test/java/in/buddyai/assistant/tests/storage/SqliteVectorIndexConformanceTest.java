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
import org.junit.jupiter.api.Test;

class SqliteVectorIndexConformanceTest extends VectorIndexConformanceTest {

  private Path dir;
  private StorageRuntime runtime;

  @BeforeEach
  void setUp() throws Exception {
    dir = Files.createTempDirectory("buddyai-vectors-");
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

  /** ADR-008 section 1: vec0 may keep a deleted vector in its chunk blobs, so delete zeroes it first. */
  @Test
  void deletedEmbeddingLeavesNoCanaryBytesInTheDatabaseFiles() throws Exception {
    float canary = Float.intBitsToFloat(0x5EADBEEF);
    float[] v = new float[in.buddyai.assistant.core.memory.VectorIndex.DIMENSION];
    java.util.Arrays.fill(v, canary);
    byte[] run = new byte[16]; // four floats, little-endian
    java.nio.ByteBuffer.wrap(run)
        .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        .putFloat(canary)
        .putFloat(canary)
        .putFloat(canary)
        .putFloat(canary);
    Path db = dir.resolve("data").resolve("buddyai.db");
    try (java.sql.Connection c = runtime.writeDataSource().getConnection()) {
      org.jooq.DSLContext dsl = org.jooq.impl.DSL.using(c, SQLDialect.SQLITE);
      new in.buddyai.assistant.core.memory.VectorIndex(dsl).upsert(id(1), v);
      // control: the canary is on disk while the vector is stored
      dsl.execute("PRAGMA wal_checkpoint(TRUNCATE)");
      org.assertj.core.api.Assertions.assertThat(containsRun(db, run)).isTrue();
      new in.buddyai.assistant.core.memory.ChunkRepository(dsl).delete(id(1));
      dsl.execute("PRAGMA wal_checkpoint(TRUNCATE)");
    }
    org.assertj.core.api.Assertions.assertThat(containsRun(db, run)).isFalse();
    Path wal = Path.of(db + "-wal");
    if (Files.exists(wal)) {
      org.assertj.core.api.Assertions.assertThat(containsRun(wal, run)).isFalse();
    }
  }

  private static boolean containsRun(Path file, byte[] run) throws java.io.IOException {
    byte[] data = Files.readAllBytes(file);
    outer:
    for (int i = 0; i + run.length <= data.length; i++) {
      for (int j = 0; j < run.length; j++) {
        if (data[i + j] != run[j]) {
          continue outer;
        }
      }
      return true;
    }
    return false;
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
