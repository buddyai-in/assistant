package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.core.memory.DecisionResult;
import in.buddyai.assistant.core.memory.FactService;
import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.util.random.RandomGenerator;
import org.jooq.impl.DSL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

class SqliteFactPromotionConformanceTest extends FactPromotionConformanceTest {

  private Path dir;
  private StorageRuntime runtime;

  @BeforeEach
  void setUp() throws Exception {
    dir = Files.createTempDirectory("buddyai-facts-");
    runtime =
        DataSourceFactory.open(
            StorageProfile.sqlite(dir.resolve("data").resolve("buddyai.db"), VecLibrary.locate()));
    new FlywayRunner(runtime.writeDataSource(), FlywayRunner.Dialect.SQLITE).migrate();
  }

  @AfterEach
  void tearDown() throws Exception {
    if (queue != null) {
      queue.close();
    }
    runtime.close();
    try (Stream<Path> files = Files.walk(dir)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private WriterQueue queue;

  @Override
  DecisionResult decideAsWriter(String subject, String id, Provenance who, boolean accept) {
    synchronized (this) {
      if (queue == null) {
        queue = WriterQueue.open(runtime, new LockdownSwitch());
      }
    }
    return queue.submit(
        tx ->
            new FactService(
                    DSL.using(
                        new org.jooq.impl.DefaultConfiguration()
                            .set(tx.connection())
                            .set(SQLDialect.SQLITE)
                            .set(new SavepointTransactionProvider(tx.connection()))),
                    clock,
                    RandomGenerator.getDefault())
                .decide(subject, id, who, accept));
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
