package in.buddyai.assistant.core.storage;

import javax.sql.DataSource;

/**
 * The open database of an install: a write side and a read-only side (ADR-006 section 2). On SQLite
 * the write side hands out plain RW connections; the writer queue (CP-P1-06) opens exactly one and
 * owns it. Reads use a small pool of read-only connections and never take the writer.
 */
public interface StorageRuntime extends AutoCloseable {

  enum Engine {
    SQLITE,
    POSTGRESQL
  }

  Engine engine();

  /** Read-write connections. Reads should go through {@link #readDataSource()}. */
  DataSource writeDataSource();

  /** Pooled connections on which every write fails. */
  DataSource readDataSource();

  /** Releases the pools. Does not throw. */
  @Override
  void close();
}
