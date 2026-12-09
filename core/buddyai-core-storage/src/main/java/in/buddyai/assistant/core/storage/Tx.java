package in.buddyai.assistant.core.storage;

import java.sql.Connection;

/**
 * Handle for one unit of work. The connection is inside an open transaction owned by the
 * {@link WriterQueue}: the unit must not commit, roll back, change autocommit or close it, and must
 * not keep it after the unit returns.
 */
public interface Tx {
  Connection connection();
}
