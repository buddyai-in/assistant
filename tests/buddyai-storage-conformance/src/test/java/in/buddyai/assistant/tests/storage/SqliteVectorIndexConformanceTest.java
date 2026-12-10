package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.core.memory.ChunkRepository;
import in.buddyai.assistant.core.memory.VectorIndex;
import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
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

  /**
   * Regression guard for sqlite-vec and secure_delete, not for our zeroing (that is covered by
   * zeroingUpdateRunsBeforeTheDelete): ADR-008 section 1 needs deleted embeddings gone from the file.
   */
  @Test
  void sqliteVecClearsDeletedVectorBytesRegressionGuard() throws Exception {
    float canary = Float.intBitsToFloat(0x5EADBEEF);
    float[] v = new float[VectorIndex.DIMENSION];
    Arrays.fill(v, canary);
    byte[] run = new byte[16]; // four floats, little-endian
    ByteBuffer.wrap(run)
        .order(ByteOrder.LITTLE_ENDIAN)
        .putFloat(canary)
        .putFloat(canary)
        .putFloat(canary)
        .putFloat(canary);
    Path db = dir.resolve("data").resolve("buddyai.db");
    try (Connection c = runtime.writeDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, SQLDialect.SQLITE);
      new VectorIndex(dsl).upsert(id(1), v);
      // control: the canary is on disk while the vector is stored
      dsl.execute("PRAGMA wal_checkpoint(TRUNCATE)");
      assertThat(containsRun(db, run)).isTrue();
      new ChunkRepository(dsl).delete(id(1));
      dsl.execute("PRAGMA wal_checkpoint(TRUNCATE)");
    }
    assertThat(containsRun(db, run)).isFalse();
    Path wal = Path.of(db + "-wal");
    if (Files.exists(wal)) {
      assertThat(containsRun(wal, run)).isFalse();
    }
  }

  private static boolean containsRun(Path file, byte[] run) throws IOException {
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
