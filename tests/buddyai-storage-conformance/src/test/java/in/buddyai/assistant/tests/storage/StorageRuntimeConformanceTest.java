package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;

/** CP-P1-05: the storage runtime behaves the same on both engines (ADR-006 section 2). */
abstract class StorageRuntimeConformanceTest {

  abstract StorageRuntime runtime();

  /** Engine-specific read-back of the settings every connection must carry. */
  abstract void assertConnectionSettings(Connection c) throws SQLException;

  /** vec_version() on SQLite; the pgvector extension on PostgreSQL. */
  abstract void assertVectorSupport(Connection c) throws SQLException;

  static String scalar(Connection c, String sql) throws SQLException {
    try (Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      assertThat(rs.next()).isTrue();
      return rs.getString(1);
    }
  }

  @Test
  void writeConnectionCarriesExpectedSettings() throws Exception {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      assertThat(c.isReadOnly()).isFalse();
      assertConnectionSettings(c);
    }
  }

  @Test
  void readConnectionCarriesExpectedSettings() throws Exception {
    try (Connection c = runtime().readDataSource().getConnection()) {
      assertConnectionSettings(c);
    }
  }

  @Test
  void vectorSupportIsAvailableOnWriteAndReadConnections() throws Exception {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      assertVectorSupport(c);
    }
    try (Connection c = runtime().readDataSource().getConnection()) {
      assertVectorSupport(c);
    }
  }

  @Test
  void writeOnReadConnectionThrows() throws Exception {
    try (Connection w = runtime().writeDataSource().getConnection();
        Statement st = w.createStatement()) {
      st.execute("CREATE TABLE rw_probe (id INTEGER PRIMARY KEY)");
    }
    try (Connection r = runtime().readDataSource().getConnection();
        Statement st = r.createStatement()) {
      assertThatThrownBy(() -> st.execute("INSERT INTO rw_probe (id) VALUES (1)"))
          .isInstanceOf(SQLException.class);
    }
  }

  @Test
  void readConnectionSeesCommittedWrites() throws Exception {
    try (Connection w = runtime().writeDataSource().getConnection();
        Statement st = w.createStatement()) {
      st.execute("CREATE TABLE rw_probe2 (id INTEGER PRIMARY KEY)");
      st.execute("INSERT INTO rw_probe2 (id) VALUES (7)");
    }
    try (Connection r = runtime().readDataSource().getConnection()) {
      assertThat(scalar(r, "SELECT id FROM rw_probe2")).isEqualTo("7");
    }
  }
}
