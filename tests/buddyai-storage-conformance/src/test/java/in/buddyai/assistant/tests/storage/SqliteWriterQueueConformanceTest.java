package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.Durability;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import in.buddyai.assistant.core.storage.StorageLockedDownException;
import java.util.Comparator;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SqliteWriterQueueConformanceTest extends WriterQueueConformanceTest {

  private Path dir;
  private StorageRuntime runtime;

  @Override
  StorageRuntime runtime() {
    if (runtime == null) {
      try {
        dir = Files.createTempDirectory("buddyai-writer-");
        runtime =
            DataSourceFactory.open(
                StorageProfile.sqlite(dir.resolve("data").resolve("buddyai.db"), VecLibrary.locate()));
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }
    return runtime;
  }

  @AfterEach
  void tearDown() throws Exception {
    queue.close();
    runtime.close();
    try (Stream<Path> files = Files.walk(dir)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private static String pragma(Connection c, String name) throws Exception {
    try (Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("PRAGMA " + name)) {
      rs.next();
      return rs.getString(1);
    }
  }

  @Test
  void durabilityIsSetBeforeBeginForEachUnit() throws Exception {
    // PRAGMA synchronous is a no-op inside a transaction, so seeing the value at the start of the
    // unit proves it was set before BEGIN IMMEDIATE.
    assertThat(queue.<String>submit(Durability.FULL, tx -> pragma(tx.connection(), "synchronous"))).isEqualTo("2");
    assertThat(queue.<String>submit(Durability.NORMAL, tx -> pragma(tx.connection(), "synchronous"))).isEqualTo("1");
    assertThat(queue.<String>submit(Durability.FULL, tx -> pragma(tx.connection(), "synchronous"))).isEqualTo("2");
  }

  @Test
  void oneConnectionIsOpenedAndKept() throws Exception {
    Connection first = queue.submit(tx -> tx.connection());
    Connection second = queue.submit(tx -> tx.connection());
    assertThat(second).isSameAs(first);
  }

  @Test
  void unitsRunOnOneWriterThreadInsideAnImmediateTransaction() throws Exception {
    Thread t1 = queue.submit(tx -> Thread.currentThread());
    Thread t2 = queue.submit(tx -> Thread.currentThread());
    assertThat(t1).isSameAs(t2).isNotSameAs(Thread.currentThread());
    // BEGIN IMMEDIATE already holds the write lock, so a second writer is refused at once.
    queue.submit(
        tx -> {
          try (Connection other = runtime().writeDataSource().getConnection();
              Statement st = other.createStatement()) {
            st.execute("PRAGMA busy_timeout = 0");
            assertThatThrownBy(() -> st.execute("BEGIN IMMEDIATE")).hasMessageContaining("BUSY");
          }
          return null;
        });
  }

  // SQLite only: PostgreSQL units do not wait in a queue.
  @Test
  void unitQueuedBeforeLockdownButRunAfterIsRefused() throws Exception {
    CountDownLatch inUnit = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CompletableFuture<Void> first =
        queue.submitAsync(
            Durability.NORMAL,
            tx -> {
              inUnit.countDown();
              release.await(30, TimeUnit.SECONDS);
              return null;
            });
    assertThat(inUnit.await(30, TimeUnit.SECONDS)).isTrue();
    CompletableFuture<Void> second =
        queue.submitAsync(
            Durability.NORMAL,
            tx -> {
              insert(tx.connection(), "late", 1);
              return null;
            });
    lockdown.lockdown();
    release.countDown();
    first.get(30, TimeUnit.SECONDS);
    assertThatThrownBy(() -> second.get(30, TimeUnit.SECONDS))
        .hasCauseInstanceOf(StorageLockedDownException.class);
    assertThat(count()).isZero();
  }

  @Test
  void unitsRunInSubmissionOrder() throws Exception {
    java.util.List<Integer> order = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    CountDownLatch gate = new CountDownLatch(1);
    CompletableFuture<Void> blocker =
        queue.submitAsync(
            Durability.NORMAL,
            tx -> {
              gate.await(30, TimeUnit.SECONDS);
              return null;
            });
    java.util.List<CompletableFuture<Void>> fs = new java.util.ArrayList<>();
    for (int i = 0; i < 200; i++) {
      int n = i;
      fs.add(
          queue.submitAsync(
              n % 2 == 0 ? Durability.FULL : Durability.NORMAL,
              tx -> {
                order.add(n);
                return null;
              }));
    }
    gate.countDown();
    blocker.get(30, TimeUnit.SECONDS);
    for (CompletableFuture<Void> f : fs) {
      f.get(30, TimeUnit.SECONDS);
    }
    assertThat(order).isEqualTo(java.util.stream.IntStream.range(0, 200).boxed().toList());
  }
}
