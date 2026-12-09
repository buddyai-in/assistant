package in.buddyai.assistant.core.audit.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.FlywayRunner.Dialect;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/**
 * CP-P1-25: the audit schema on both engines (ADR-006 section 3, ADR-007). Append-only is enforced
 * by the database itself, not only by Java.
 */
abstract class AuditSchemaConformanceTest {

  static final String GENESIS = "sha256:" + "0".repeat(64);
  static final String HASH_B = "sha256:" + "b".repeat(64);

  abstract DataSource dataSource() throws Exception;

  abstract Dialect dialect();

  /** Applies the audit module migrations (own history table) to the empty database. */
  void migrate() throws Exception {
    Flyway.configure()
        .dataSource(dataSource())
        .locations("classpath:db/migration/audit/" + dialect().folder())
        .table("flyway_history_audit")
        .load()
        .migrate();
  }

  Connection open() throws Exception {
    return dataSource().getConnection();
  }

  private void insertEvent(Connection c, long seq, String eventId, String type) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement(
            "INSERT INTO audit_events (seq, event_id, event_type, recorded_at, observed_at, key_id,"
                + " payload, payload_digest, prev_hash, hash) VALUES (?,?,?,?,?,?,?,?,?,?)")) {
      ps.setLong(1, seq);
      ps.setString(2, eventId);
      ps.setString(3, type);
      ps.setLong(4, 1_700_000_000_000L);
      ps.setLong(5, 1_700_000_000_000L);
      ps.setString(6, "01KEY00000000000000000000A");
      ps.setBytes(7, new byte[] {1, 2, 3});
      ps.setString(8, "sha256:" + "a".repeat(64));
      ps.setString(9, GENESIS);
      ps.setString(10, HASH_B);
      ps.executeUpdate();
    }
  }

  private void insertAnchor(Connection c) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement(
            "INSERT INTO audit_anchors (seq, install_id, hash, recorded_at, signer_key_id, statement,"
                + " signature) VALUES (?,?,?,?,?,?,?)")) {
      ps.setLong(1, 10);
      ps.setString(2, "01INSTALL0000000000000000A");
      ps.setString(3, HASH_B);
      ps.setLong(4, 1);
      ps.setString(5, "01SIGNER0000000000000000A");
      ps.setBytes(6, new byte[] {1});
      ps.setBytes(7, new byte[] {2});
      ps.executeUpdate();
    }
  }

  private void insertKey(Connection c) throws SQLException {
    try (PreparedStatement ps =
        c.prepareStatement(
            "INSERT INTO subject_keys (key_id, subject_id, kek_id, wrapped_dek, created_at)"
                + " VALUES (?,?,?,?,?)")) {
      ps.setString(1, "01KEY00000000000000000000A");
      ps.setString(2, "owner");
      ps.setString(3, "kek1");
      ps.setBytes(4, new byte[] {1, 2});
      ps.setLong(5, 1);
      ps.executeUpdate();
    }
  }

  private void exec(Connection c, String sql) throws SQLException {
    try (Statement st = c.createStatement()) {
      st.execute(sql);
    }
  }

  private long count(Connection c, String table) throws SQLException {
    try (Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
      rs.next();
      return rs.getLong(1);
    }
  }

  @Test
  void migrationCreatesTheFourAuditTables() throws Exception {
    migrate();
    try (Connection c = open()) {
      for (String t : new String[] {"audit_events", "audit_chain_head", "audit_anchors", "subject_keys"}) {
        assertThat(count(c, t)).as(t).isGreaterThanOrEqualTo(0);
      }
    }
  }

  @Test
  void updateOnAuditEventsIsRejected() throws Exception {
    migrate();
    try (Connection c = open()) {
      insertEvent(c, 1, "01EVT00000000000000000000A", "memory.fact.written");
      assertThatThrownBy(() -> exec(c, "UPDATE audit_events SET hash = 'sha256:x' WHERE seq = 1"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("append-only");
      assertThatThrownBy(() -> exec(c, "UPDATE audit_events SET seq = 7")).isInstanceOf(SQLException.class);
    }
  }

  @Test
  void deleteOnAuditEventsIsRejected() throws Exception {
    migrate();
    try (Connection c = open()) {
      insertEvent(c, 1, "01EVT00000000000000000000A", "memory.fact.written");
      assertThatThrownBy(() -> exec(c, "DELETE FROM audit_events WHERE seq = 1"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("append-only");
      assertThatThrownBy(() -> exec(c, "DELETE FROM audit_events")).isInstanceOf(SQLException.class);
      assertThat(count(c, "audit_events")).isEqualTo(1);
    }
  }

  @Test
  void duplicateSeqAndDuplicateEventIdAreRejected() throws Exception {
    migrate();
    try (Connection c = open()) {
      insertEvent(c, 1, "01EVT00000000000000000000A", "memory.fact.written");
      assertThatThrownBy(() -> insertEvent(c, 1, "01EVT00000000000000000000B", "memory.fact.written"))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(() -> insertEvent(c, 2, "01EVT00000000000000000000A", "memory.fact.written"))
          .isInstanceOf(SQLException.class);
    }
  }

  @Test
  void seqBelowOneIsRejected() throws Exception {
    migrate();
    try (Connection c = open()) {
      assertThatThrownBy(() -> insertEvent(c, 0, "01EVT00000000000000000000A", "memory.fact.written"))
          .isInstanceOf(SQLException.class);
    }
  }

  @Test
  void eventTypeIsFreeTextWithoutCheck() throws Exception {
    migrate();
    try (Connection c = open()) {
      insertEvent(c, 1, "01EVT00000000000000000000A", "some.future_type");
      assertThat(count(c, "audit_events")).isEqualTo(1);
    }
  }

  @Test
  void seqHolds64BitValues() throws Exception {
    migrate();
    long big = 1L << 40;
    try (Connection c = open()) {
      insertEvent(c, big, "01EVT00000000000000000000A", "memory.fact.written");
      try (Statement st = c.createStatement();
          ResultSet rs = st.executeQuery("SELECT seq FROM audit_events")) {
        rs.next();
        assertThat(rs.getLong(1)).isEqualTo(big);
      }
    }
  }

  @Test
  void chainHeadStartsAtGenesisAndCanOnlyMoveForward() throws Exception {
    migrate();
    try (Connection c = open()) {
      try (Statement st = c.createStatement();
          ResultSet rs = st.executeQuery("SELECT seq, hash FROM audit_chain_head")) {
        assertThat(rs.next()).isTrue();
        assertThat(rs.getLong(1)).isZero();
        assertThat(rs.getString(2)).isEqualTo(GENESIS);
        assertThat(rs.next()).isFalse();
      }
      assertThatThrownBy(() -> exec(c, "DELETE FROM audit_chain_head")).isInstanceOf(SQLException.class);
      assertThatThrownBy(
              () -> exec(c, "INSERT INTO audit_chain_head (id, seq, hash) VALUES (2, 0, 'x')"))
          .isInstanceOf(SQLException.class);
      exec(c, "UPDATE audit_chain_head SET seq = 5, hash = '" + HASH_B + "'");
      assertThatThrownBy(() -> exec(c, "UPDATE audit_chain_head SET seq = 4"))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(() -> exec(c, "UPDATE audit_chain_head SET seq = 5"))
          .isInstanceOf(SQLException.class);
    }
  }

  @Test
  void anchorsAreAppendOnly() throws Exception {
    migrate();
    try (Connection c = open()) {
      insertAnchor(c);
      assertThatThrownBy(() -> exec(c, "UPDATE audit_anchors SET hash = 'sha256:x'"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("append-only");
      assertThatThrownBy(() -> exec(c, "DELETE FROM audit_anchors")).isInstanceOf(SQLException.class);
      assertThat(count(c, "audit_anchors")).isEqualTo(1);
    }
  }

  @Test
  void subjectKeysRowsCanBeDeletedForCryptoShredding() throws Exception {
    migrate();
    try (Connection c = open()) {
      insertKey(c);
      assertThatThrownBy(() -> insertKey(c)).isInstanceOf(SQLException.class);
      exec(c, "DELETE FROM subject_keys WHERE subject_id = 'owner'");
      assertThat(count(c, "subject_keys")).isZero();
    }
  }
}
