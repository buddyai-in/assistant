package in.buddyai.assistant.core.storage;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * Serialises writes (ADR-006 section 2). On SQLite one thread owns the only read-write connection and
 * runs each unit in {@code BEGIN IMMEDIATE}; on PostgreSQL units run in their own pooled transaction
 * (blocking {@code submit} on the caller's thread). A failing unit rolls back alone. Reads never go
 * through the queue.
 */
public interface WriterQueue extends AutoCloseable {

  /** Opens the queue for {@code runtime}; on SQLite it opens and keeps the single writer connection. */
  static WriterQueue open(StorageRuntime runtime, LockdownSwitch lockdown) {
    return switch (runtime.engine()) {
      case SQLITE -> new SqliteWriterQueue(runtime, lockdown);
      case POSTGRESQL -> new PassThroughWriterQueue(runtime, lockdown);
    };
  }

  /**
   * Queues {@code unit}. The future fails with the unit's own exception, with
   * {@link StorageLockedDownException} if lockdown is set when the unit would run, or with
   * {@link StorageException} if the queue is closed.
   */
  <T> CompletableFuture<T> submitAsync(Durability durability, UnitOfWork<T> unit);

  /** Blocking form with {@link Durability#NORMAL}. */
  default <T> T submit(UnitOfWork<T> unit) {
    return submit(Durability.NORMAL, unit);
  }

  /**
   * Blocking form. Rethrows the unit's runtime exception as is; a checked one (for example
   * {@link java.sql.SQLException}) arrives as the cause of a {@link StorageException}.
   *
   * <p><b>Interruption:</b> if the waiting thread is interrupted this throws, but the unit may
   * already be queued or running and can still commit. Do not retry blindly: use an idempotency key
   * or check the outcome first, or the write may happen twice.
   *
   * <p>Must not be called from inside a unit of work ({@link IllegalStateException}); the same holds
   * for {@link #submitAsync} and {@link #close()}.
   */
  default <T> T submit(Durability durability, UnitOfWork<T> unit) {
    try {
      return submitAsync(durability, unit).get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new StorageException("Interrupted while waiting for a write", e);
    } catch (ExecutionException e) {
      throw Failures.unwrap(e.getCause());
    }
  }

  /**
   * Refuses new units, runs every unit already queued, then releases the writer connection.
   * Idempotent; does not throw.
   */
  @Override
  void close();
}
