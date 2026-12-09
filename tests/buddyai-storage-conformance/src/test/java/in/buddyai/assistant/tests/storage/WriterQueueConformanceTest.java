package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.Durability;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageException;
import in.buddyai.assistant.core.storage.StorageLockedDownException;
import in.buddyai.assistant.core.storage.StorageRuntime;
import in.buddyai.assistant.core.storage.WriterQueue;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** CP-P1-06: the writer queue behaves the same on both engines (ADR-006 section 2, ADR-007 section 5). */
abstract class WriterQueueConformanceTest {

  /** Lazily opens the runtime for the current test (called from the shared {@code @BeforeEach}). */
  abstract StorageRuntime runtime();

  LockdownSwitch lockdown;
  WriterQueue queue;

  @BeforeEach
  void openQueue() throws Exception {
    try (Connection c = runtime().writeDataSource().getConnection();
        Statement st = c.createStatement()) {
      st.execute("CREATE TABLE wq_items (k VARCHAR(64) PRIMARY KEY, v INTEGER NOT NULL)");
    }
    lockdown = new LockdownSwitch();
    queue = WriterQueue.open(runtime(), lockdown);
  }

  static void insert(Connection c, String k, int v) throws Exception {
    try (PreparedStatement ps = c.prepareStatement("INSERT INTO wq_items(k, v) VALUES (?, ?)")) {
      ps.setString(1, k);
      ps.setInt(2, v);
      ps.executeUpdate();
    }
  }

  long count() throws Exception {
    try (Connection c = runtime().readDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM wq_items")) {
      rs.next();
      return rs.getLong(1);
    }
  }

  private List<String> keys() throws Exception {
    List<String> out = new ArrayList<>();
    try (Connection c = runtime().readDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT k FROM wq_items")) {
      while (rs.next()) {
        out.add(rs.getString(1));
      }
    }
    return out;
  }

  @Test
  void sixteenThreadsTimesHundredUnitsAllCommit() throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(16);
    try {
      List<Future<?>> fs = new ArrayList<>();
      for (int t = 0; t < 16; t++) {
        int thread = t;
        fs.add(
            pool.submit(
                () -> {
                  for (int i = 0; i < 100; i++) {
                    String k = thread + "-" + i;
                    int v = i;
                    queue.submit(
                        tx -> {
                          insert(tx.connection(), k, v);
                          return null;
                        });
                  }
                  return null;
                }));
      }
      for (Future<?> f : fs) {
        f.get(120, TimeUnit.SECONDS); // any SQLITE_BUSY or lost unit surfaces here
      }
    } finally {
      pool.shutdownNow();
    }
    assertThat(count()).isEqualTo(1600);
  }

  @Test
  void readsDoNotBlockWhileWritesRun() throws Exception {
    CountDownLatch inUnit = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CompletableFuture<Void> slow =
        queue.submitAsync(
            Durability.NORMAL,
            tx -> {
              insert(tx.connection(), "slow", 1);
              inUnit.countDown();
              release.await(30, TimeUnit.SECONDS);
              return null;
            });
    assertThat(inUnit.await(30, TimeUnit.SECONDS)).isTrue();
    assertThat(count()).isZero(); // uncommitted write is invisible, and the read did not wait
    release.countDown();
    slow.get(30, TimeUnit.SECONDS);
    assertThat(count()).isEqualTo(1);
  }

  @Test
  void failingUnitRollsBackAlone() throws Exception {
    queue.submit(
        tx -> {
          insert(tx.connection(), "before", 1);
          return null;
        });
    assertThatThrownBy(
            () ->
                queue.submit(
                    tx -> {
                      insert(tx.connection(), "doomed", 2);
                      throw new IllegalStateException("boom");
                    }))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("boom");
    queue.submit(
        tx -> {
          insert(tx.connection(), "after", 3);
          return null;
        });
    assertThat(keys()).containsExactlyInAnyOrder("before", "after");
  }

  @Test
  void sqlErrorInsideUnitRollsBackAndQueueKeepsWorking() throws Exception {
    queue.submit(
        tx -> {
          insert(tx.connection(), "dup", 1);
          return null;
        });
    assertThatThrownBy(
            () ->
                queue.submit(
                    tx -> {
                      insert(tx.connection(), "fresh", 2);
                      insert(tx.connection(), "dup", 3); // primary key violation
                      return null;
                    }))
        .isInstanceOf(StorageException.class)
        .hasCauseInstanceOf(java.sql.SQLException.class);
    assertThat(keys()).containsExactly("dup");
    assertThat(queue.<Integer>submit(tx -> 42)).isEqualTo(42);
  }

  @Test
  void checkedExceptionIsWrappedInStorageException() {
    assertThatThrownBy(
            () ->
                queue.submit(
                    tx -> {
                      throw new IOException("disk");
                    }))
        .isInstanceOf(StorageException.class)
        .hasCauseInstanceOf(IOException.class);
  }

  @Test
  void returnsTheUnitsResult() throws Exception {
    assertThat(queue.<String>submit(tx -> "ok")).isEqualTo("ok");
  }

  @Test
  void afterLockdownWritesThrowAndReadsStillWork() throws Exception {
    queue.submit(
        tx -> {
          insert(tx.connection(), "a", 1);
          return null;
        });
    lockdown.lockdown();
    assertThatThrownBy(
            () ->
                queue.submit(
                    tx -> {
                      insert(tx.connection(), "b", 2);
                      return null;
                    }))
        .isInstanceOf(StorageLockedDownException.class);
    assertThatThrownBy(() -> queue.submitAsync(Durability.FULL, tx -> null).get(10, TimeUnit.SECONDS))
        .hasCauseInstanceOf(StorageLockedDownException.class);
    assertThat(keys()).containsExactly("a");
  }

  @Test
  void lockdownCanBeReleased() throws Exception {
    lockdown.lockdown();
    assertThat(lockdown.isLockedDown()).isTrue();
    lockdown.release();
    assertThat(queue.<Integer>submit(tx -> 1)).isEqualTo(1);
  }

  @Test
  void closeDrainsQueuedUnitsThenRefusesNewOnes() throws Exception {
    CountDownLatch inUnit = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    List<CompletableFuture<Void>> futures = new ArrayList<>();
    futures.add(
        queue.submitAsync(
            Durability.NORMAL,
            tx -> {
              inUnit.countDown();
              release.await(30, TimeUnit.SECONDS);
              return null;
            }));
    assertThat(inUnit.await(30, TimeUnit.SECONDS)).isTrue();
    for (int i = 0; i < 50; i++) {
      String k = "q" + i;
      futures.add(
          queue.submitAsync(
              Durability.NORMAL,
              tx -> {
                insert(tx.connection(), k, 1);
                return null;
              }));
    }
    Thread closer = new Thread(queue::close);
    closer.start();
    Thread.sleep(200);
    assertThatThrownBy(() -> queue.submit(tx -> null)).isInstanceOf(StorageException.class);
    release.countDown();
    closer.join(30_000);
    assertThat(closer.isAlive()).isFalse();
    for (CompletableFuture<Void> f : futures) {
      f.get(1, TimeUnit.SECONDS);
    }
    assertThat(count()).isEqualTo(50);
  }

  @Test
  void closeIsIdempotent() {
    queue.close();
    queue.close();
  }

  @Test
  void everySubmittedUnitRunsExactlyOnce() throws Exception {
    AtomicInteger runs = new AtomicInteger();
    List<CompletableFuture<Void>> fs = new ArrayList<>();
    for (int i = 0; i < 200; i++) {
      fs.add(
          queue.submitAsync(
              Durability.FULL,
              tx -> {
                runs.incrementAndGet();
                return null;
              }));
    }
    for (CompletableFuture<Void> f : fs) {
      f.get(60, TimeUnit.SECONDS);
    }
    assertThat(runs.get()).isEqualTo(200);
  }

  @Test
  void submitFromInsideAUnitIsRefused() {
    assertThatThrownBy(() -> queue.submit(tx -> queue.submit(inner -> 1)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void submitAsyncFromInsideAUnitIsRefused() {
    assertThatThrownBy(() -> queue.submit(tx -> queue.submitAsync(Durability.NORMAL, inner -> 1)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void closeFromInsideAUnitIsRefusedAndTheQueueSurvives() throws Exception {
    assertThatThrownBy(
            () ->
                queue.submit(
                    tx -> {
                      queue.close();
                      return null;
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(queue.<Integer>submit(tx -> 5)).isEqualTo(5);
  }

  @Test
  void aRefusedNestedSubmitRollsTheOuterUnitBack() throws Exception {
    assertThatThrownBy(
            () ->
                queue.submit(
                    tx -> {
                      insert(tx.connection(), "outer", 1);
                      return queue.submit(inner -> 1);
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(count()).isZero();
  }
}
