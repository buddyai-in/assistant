package in.buddyai.assistant.core.storage;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One thread, one read-write connection, {@code BEGIN IMMEDIATE} per unit. */
final class SqliteWriterQueue implements WriterQueue {

  private final LockdownSwitch lockdown;
  private final Connection connection;
  private final ThreadPoolExecutor executor;
  private final ThreadLocal<Boolean> inUnit = new ThreadLocal<>();

  /** A unit that submits or closes would deadlock (SQLite) or open a second transaction (PostgreSQL). */
  private void refuseReentry() {
    if (inUnit.get() != null) {
      throw new IllegalStateException(
          "Re-entrant WriterQueue use from inside a unit of work: do the work on the unit's Tx");
    }
  }

  private Durability current; // touched only by the writer thread

  SqliteWriterQueue(StorageRuntime runtime, LockdownSwitch lockdown) {
    this.lockdown = Objects.requireNonNull(lockdown, "lockdown");
    try {
      this.connection = runtime.writeDataSource().getConnection();
      this.connection.setAutoCommit(true); // transactions are explicit BEGIN IMMEDIATE ... COMMIT
    } catch (SQLException e) {
      throw new StorageException("Cannot open the SQLite writer connection", e);
    }
    this.executor =
        new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(),
            r -> {
              Thread t = new Thread(r, "buddyai-sqlite-writer");
              t.setDaemon(true);
              return t;
            });
  }

  @Override
  public <T> CompletableFuture<T> submitAsync(Durability durability, UnitOfWork<T> unit) {
    Objects.requireNonNull(durability, "durability");
    Objects.requireNonNull(unit, "unit");
    refuseReentry();
    CompletableFuture<T> result = new CompletableFuture<>();
    try {
      lockdown.requireOpen();
      executor.execute(() -> run(durability, unit, result));
    } catch (StorageLockedDownException e) {
      result.completeExceptionally(e);
    } catch (RejectedExecutionException e) {
      result.completeExceptionally(new StorageException("The writer queue is closed", e));
    }
    return result;
  }

  private <T> void run(Durability durability, UnitOfWork<T> unit, CompletableFuture<T> result) {
    boolean began = false;
    try {
      lockdown.requireOpen(); // checked again: lockdown may have been set while this unit waited
      setDurability(durability); // must precede BEGIN: the pragma is a no-op inside a transaction
      exec("BEGIN IMMEDIATE");
      began = true;
      inUnit.set(Boolean.TRUE);
      T value;
      try {
        value = unit.run(() -> connection);
      } finally {
        inUnit.remove();
      }
      exec("COMMIT");
      began = false;
      result.complete(value);
    } catch (Throwable t) {
      if (began) {
        try {
          exec("ROLLBACK");
        } catch (SQLException rollbackFailure) {
          t.addSuppressed(rollbackFailure);
        }
      }
      result.completeExceptionally(t);
    }
  }

  private void setDurability(Durability d) throws SQLException {
    if (d != current) {
      exec("PRAGMA synchronous = " + (d == Durability.FULL ? "FULL" : "NORMAL"));
      current = d;
    }
  }

  private void exec(String sql) throws SQLException {
    try (Statement st = connection.createStatement()) {
      st.execute(sql);
    }
  }

  @Override
  public void close() {
    refuseReentry();
    executor.shutdown(); // queued units still run
    boolean interrupted = false;
    while (true) {
      try {
        if (executor.awaitTermination(1, TimeUnit.MINUTES)) {
          break;
        }
      } catch (InterruptedException e) {
        interrupted = true;
      }
    }
    try {
      connection.close();
    } catch (SQLException ignored) {
      // nothing left to do
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }
}
