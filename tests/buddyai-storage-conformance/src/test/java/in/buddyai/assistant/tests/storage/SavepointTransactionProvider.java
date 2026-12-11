package in.buddyai.assistant.tests.storage;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.ArrayDeque;
import java.util.Deque;
import org.jooq.TransactionContext;
import org.jooq.TransactionProvider;
import org.jooq.exception.DataAccessException;

/**
 * jOOQ transactions as savepoints on a connection whose real transaction the writer queue owns
 * (SQLite {@code BEGIN IMMEDIATE}); jOOQ's default provider would toggle autoCommit and fail there.
 */
final class SavepointTransactionProvider implements TransactionProvider {

  private final Connection connection;
  private final Deque<Savepoint> open = new ArrayDeque<>();

  SavepointTransactionProvider(Connection connection) {
    this.connection = connection;
  }

  @Override
  public void begin(TransactionContext ctx) {
    try {
      open.push(connection.setSavepoint());
    } catch (SQLException e) {
      throw new DataAccessException("savepoint", e);
    }
  }

  @Override
  public void commit(TransactionContext ctx) {
    try {
      connection.releaseSavepoint(open.pop());
    } catch (SQLException e) {
      throw new DataAccessException("release savepoint", e);
    }
  }

  @Override
  public void rollback(TransactionContext ctx) {
    try {
      Savepoint sp = open.pop();
      connection.rollback(sp);
      connection.releaseSavepoint(sp);
    } catch (SQLException e) {
      throw new DataAccessException("rollback to savepoint", e);
    }
  }
}
