package in.buddyai.assistant.core.audit.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.FlywayRunner.Dialect;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

class SqliteAuditSchemaConformanceTest extends AuditSchemaConformanceTest {

  private static final String COLS =
      "(seq, event_id, event_type, recorded_at, observed_at, key_id, payload, payload_digest, prev_hash, hash)";

  @TempDir Path dir;
  private SQLiteDataSource ds;

  @BeforeEach
  void setUp() {
    ds = new SQLiteDataSource();
    ds.setUrl("jdbc:sqlite:" + dir.resolve("audit.db").toAbsolutePath());
  }

  @Override
  DataSource dataSource() {
    return ds;
  }

  @Override
  Dialect dialect() {
    return Dialect.SQLITE;
  }

  private static String event(String seq, String eventId) {
    return " " + COLS + " VALUES (" + seq + ", '" + eventId + "', 'x.y', 1, 1, 'k', x'01', 'd', 'p', 'h')";
  }

  private static void run(Connection c, String sql) throws SQLException {
    try (Statement st = c.createStatement()) {
      st.execute(sql);
    }
  }

  private static String one(Connection c, String sql) throws SQLException {
    try (Statement st = c.createStatement();
        ResultSet rs = st.executeQuery(sql)) {
      rs.next();
      return rs.getString(1);
    }
  }

  /** SQLite REPLACE deletes the conflicting row without firing DELETE triggers. */
  @Test
  void insertOrReplaceCannotOverwriteAnEvent() throws Exception {
    migrate();
    try (Connection c = open()) {
      run(c, "INSERT INTO audit_events" + event("1", "E1"));
      assertThatThrownBy(() -> run(c, "INSERT OR REPLACE INTO audit_events" + event("1", "E2")))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(() -> run(c, "REPLACE INTO audit_events" + event("2", "E1")))
          .isInstanceOf(SQLException.class);
      assertThat(one(c, "SELECT event_id FROM audit_events WHERE seq = 1")).isEqualTo("E1");
    }
  }

  @Test
  void insertOrReplaceCannotOverwriteAnAnchor() throws Exception {
    migrate();
    try (Connection c = open()) {
      String ins =
          " INTO audit_anchors (seq, install_id, hash, recorded_at, signer_key_id, statement, signature)"
              + " VALUES (10, 'i', '%s', 1, 's', x'01', x'02')";
      run(c, "INSERT" + ins.formatted("h1"));
      assertThatThrownBy(() -> run(c, "INSERT OR REPLACE" + ins.formatted("h2")))
          .isInstanceOf(SQLException.class);
      assertThat(one(c, "SELECT hash FROM audit_anchors")).isEqualTo("h1");
    }
  }

  @Test
  void insertOrReplaceCannotRewindTheChainHead() throws Exception {
    migrate();
    try (Connection c = open()) {
      run(c, "UPDATE audit_chain_head SET seq = 5, hash = 'h5'");
      assertThatThrownBy(
              () -> run(c, "INSERT OR REPLACE INTO audit_chain_head (id, seq, hash) VALUES (1, 0, 'h0')"))
          .isInstanceOf(SQLException.class);
      assertThat(one(c, "SELECT seq FROM audit_chain_head")).isEqualTo("5");
    }
  }

  /** Tables are not STRICT, so a text seq would otherwise sort above every integer. */
  @Test
  void textSeqIsRejected() throws Exception {
    migrate();
    try (Connection c = open()) {
      assertThatThrownBy(() -> run(c, "INSERT INTO audit_events" + event("'zz'", "E1")))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(
              () ->
                  run(
                      c,
                      "INSERT INTO audit_anchors (seq, install_id, hash, recorded_at, signer_key_id,"
                          + " statement, signature) VALUES ('zz', 'i', 'h', 1, 's', x'01', x'02')"))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(() -> run(c, "UPDATE audit_chain_head SET seq = 'zz'"))
          .isInstanceOf(SQLException.class);
      assertThat(one(c, "SELECT typeof(seq) FROM audit_chain_head")).isEqualTo("integer");
    }
  }
}
