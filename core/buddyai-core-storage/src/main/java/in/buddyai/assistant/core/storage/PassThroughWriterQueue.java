package in.buddyai.assistant.core.storage;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * PostgreSQL: MVCC and row locks already serialise conflicting writers, so each unit gets its own
 * pooled connection and transaction. Blocking submits run on the caller's thread, async ones on
 * virtual threads; close waits for in-flight units.
 */
final class PassThroughWriterQueue implements WriterQueue {

  private final StorageRuntime runtime;
  private final LockdownSwitch lockdown;
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
  private final Object monitor = new Object();
  private final ThreadLocal<Boolean> inUnit = new ThreadLocal<>();

  /** A unit that submits or closes would deadlock (SQLite) or open a second transaction (PostgreSQL). */
  private void refuseReentry() {
    if (inUnit.get() != null) {
      throw new IllegalStateException(
          "Re-entrant WriterQueue use from inside a unit of work: do the work on the unit's Tx");
    }
  }

  private int inFlight;
  private boolean closed;

  PassThroughWriterQueue(StorageRuntime runtime, LockdownSwitch lockdown) {
    this.runtime = Objects.requireNonNull(runtime, "runtime");
    this.lockdown = Objects.requireNonNull(lockdown, "lockdown");
  }

  /** Registers an in-flight unit, or fails when closed. */
  private boolean enter() {
    synchronized (monitor) {
      if (closed) {
        return false;
      }
      inFlight++;
      return true;
    }
  }

  private void leave() {
    synchronized (monitor) {
      inFlight--;
      monitor.notifyAll();
    }
  }

  @Override
  public <T> CompletableFuture<T> submitAsync(Durability durability, UnitOfWork<T> unit) {
    Objects.requireNonNull(durability, "durability");
    Objects.requireNonNull(unit, "unit");
    refuseReentry();
    CompletableFuture<T> result = new CompletableFuture<>();
    if (!enter()) {
      result.completeExceptionally(new StorageException("The writer queue is closed", null));
      return result;
    }
    try {
      executor.execute(
          () -> {
            try {
              run(unit, result);
            } finally {
              leave();
            }
          });
    } catch (RuntimeException e) {
      leave();
      result.completeExceptionally(e);
    }
    return result;
  }

  @Override
  public <T> T submit(Durability durability, UnitOfWork<T> unit) {
    Objects.requireNonNull(durability, "durability");
    Objects.requireNonNull(unit, "unit");
    refuseReentry();
    if (!enter()) {
      throw new StorageException("The writer queue is closed", null);
    }
    CompletableFuture<T> result = new CompletableFuture<>();
    try {
      run(unit, result);
    } finally {
      leave();
    }
    return result.isCompletedExceptionally() ? rethrow(result) : result.join();
  }

  private static <T> T rethrow(CompletableFuture<T> failed) {
    try {
      failed.join();
      throw new IllegalStateException("unreachable");
    } catch (java.util.concurrent.CompletionException e) {
      throw Failures.unwrap(e.getCause());
    }
  }

  private <T> void run(UnitOfWork<T> unit, CompletableFuture<T> result) {
    try {
      lockdown.requireOpen();
      try (Connection c = runtime.writeDataSource().getConnection()) {
        c.setAutoCommit(false);
        try {
          inUnit.set(Boolean.TRUE);
          T value;
          try {
            value = unit.run(() -> c);
          } finally {
            inUnit.remove();
          }
          c.commit();
          result.complete(value);
        } catch (Throwable t) {
          try {
            c.rollback();
          } catch (SQLException rollbackFailure) {
            t.addSuppressed(rollbackFailure);
          }
          result.completeExceptionally(t);
        }
      }
    } catch (Throwable t) {
      result.completeExceptionally(t);
    }
  }

  @Override
  public void close() {
    refuseReentry();
    boolean interrupted = false;
    synchronized (monitor) {
      closed = true;
      while (inFlight > 0) {
        try {
          monitor.wait();
        } catch (InterruptedException e) {
          interrupted = true;
        }
      }
    }
    executor.shutdown();
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }
}
