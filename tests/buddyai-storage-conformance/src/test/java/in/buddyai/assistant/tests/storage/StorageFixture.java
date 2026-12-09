package in.buddyai.assistant.tests.storage;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * One engine under test (ADR-004). Hides connection set-up, migration and the few SQL statements
 * that differ per dialect (full-text and vector search sit outside jOOQ, behind per-engine code).
 */
interface StorageFixture extends AutoCloseable {

  /** Engine name for reports: {@code sqlite} or {@code postgresql}. */
  String engine();

  /** Applies the Flyway migrations from {@code db/migration/<dialect>/}. */
  void migrate();

  /** Opens a new, independent connection (the caller closes it). */
  Connection open() throws SQLException;

  /** One-parameter query (search text) returning doc ids, best match first. */
  String ftsQuerySql();

  /** Insert of (id, vector text such as {@code [1,0,0]}) into {@code vec_items}. */
  String insertVectorSql();

  /** One-parameter query (vector text) returning the ids of the {@code k} nearest rows. */
  String knnSql(int k);

  @Override
  void close() throws Exception;
}
