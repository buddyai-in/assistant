package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** CP-P1-16: knowledge-graph schema behaves the same on both engines (ADR-002, ADR-004, ADR-006). */
abstract class GraphSchemaConformanceTest {

  static final String E1 = "01HZX0000000000000000000E1";
  static final String E2 = "01HZX0000000000000000000E2";
  static final String R1 = "01HZX0000000000000000000R1";
  static final String F1 = "01HZX0000000000000000000F1";
  static final String F2 = "01HZX0000000000000000000F2";
  static final String P1 = "01HZX0000000000000000000P1";
  static final long BIG = 4_102_444_800_123L; // beyond 32 bits

  abstract StorageRuntime runtime();

  void exec(String sql, Object... args) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection();
        PreparedStatement ps = c.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        ps.setObject(i + 1, args[i]);
      }
      ps.executeUpdate();
    }
  }

  List<List<Object>> query(String sql, Object... args) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection();
        PreparedStatement ps = c.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        ps.setObject(i + 1, args[i]);
      }
      try (ResultSet rs = ps.executeQuery()) {
        int n = rs.getMetaData().getColumnCount();
        List<List<Object>> rows = new ArrayList<>();
        while (rs.next()) {
          List<Object> row = new ArrayList<>();
          for (int i = 1; i <= n; i++) {
            Object v = rs.getObject(i);
            row.add(v instanceof Number num && !(v instanceof Long) ? Long.valueOf(num.longValue()) : v);
          }
          rows.add(row);
        }
        return rows;
      }
    }
  }

  void entity(String id) throws SQLException {
    exec(
        "INSERT INTO entities (id, subject_id, kind, name, created_at) VALUES (?, 'owner', 'PERSON', ?, ?)",
        id,
        "Asha आशा " + id,
        BIG);
  }

  @FunctionalInterface
  interface TxWork {
    void run(Connection c) throws SQLException;
  }

  /** One transaction; deferred constraints are checked at commit. */
  void tx(TxWork work) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      c.setAutoCommit(false);
      try {
        work.run(c);
        c.commit();
      } catch (SQLException | RuntimeException e) {
        c.rollback();
        throw e;
      }
    }
  }

  private static void run(Connection c, String sql, Object... args) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) {
        ps.setObject(i + 1, args[i]);
      }
      ps.executeUpdate();
    }
  }

  static final String FACT_SQL =
      "INSERT INTO facts (id, subject_id, entity_id, predicate, current_version, created_at) "
          + "VALUES (?, 'owner', ?, 'birthday', ?, ?)";
  static final String VERSION_SQL =
      "INSERT INTO fact_versions (fact_id, version, value, trust_level, source, origin_event_id, "
          + "valid_from, retracted, created_at) VALUES (?, ?, '1990-01-02', ?, 'chat', NULL, ?, ?, ?)";

  /** Fact with its first version in one transaction (current_version FK is deferred). */
  void factWithVersion(String id, String entityId, String trust) throws SQLException {
    tx(
        c -> {
          run(c, FACT_SQL, id, entityId, 1L, BIG);
          run(c, VERSION_SQL, id, 1L, trust, BIG, false, BIG + 1);
        });
  }

  private void version(String factId, long version, String trust) throws SQLException {
    exec(VERSION_SQL, factId, version, trust, BIG, false, BIG + 1);
  }

  @Test
  void entityRelationFactVersionAndProposalRoundTrip() throws Exception {
    entity(E1);
    entity(E2);
    exec(
        "INSERT INTO relations (id, subject_id, from_entity_id, to_entity_id, kind, trust_level, created_at) "
            + "VALUES (?, 'owner', ?, ?, 'SPOUSE_OF', 'TRUSTED_USER', ?)",
        R1,
        E1,
        E2,
        BIG);
    factWithVersion(F1, E1, "TRUSTED_USER");
    exec(
        "INSERT INTO fact_proposals (id, subject_id, entity_id, predicate, value, trust_level, source, "
            + "origin_event_id, status, created_at, decided_at) "
            + "VALUES (?, 'owner', ?, 'birthday', '1991-01-02', 'UNTRUSTED_EXTERNAL', 'email', ?, 'PENDING', ?, NULL)",
        P1,
        E1,
        "01HZX0000000000000000000BB",
        BIG);

    assertThat(query("SELECT id, kind, name, created_at FROM entities WHERE id = ?", E1))
        .containsExactly(List.of(E1, "PERSON", "Asha आशा " + E1, BIG));
    assertThat(query("SELECT from_entity_id, to_entity_id, kind, trust_level, created_at FROM relations"))
        .containsExactly(List.of(E1, E2, "SPOUSE_OF", "TRUSTED_USER", BIG));
    assertThat(query("SELECT entity_id, predicate, current_version, created_at FROM facts"))
        .containsExactly(List.of(E1, "birthday", 1L, BIG));
    assertThat(
            query(
                "SELECT fact_id, version, value, trust_level, source, valid_from, "
                    + "CASE WHEN retracted THEN 1 ELSE 0 END, created_at FROM fact_versions"))
        .containsExactly(
            Arrays.asList(F1, 1L, "1990-01-02", "TRUSTED_USER", "chat", BIG, 0L, BIG + 1));
    assertThat(query("SELECT value, trust_level, status, decided_at FROM fact_proposals"))
        .containsExactly(java.util.Arrays.asList("1991-01-02", "UNTRUSTED_EXTERNAL", "PENDING", null));
  }

  @Test
  void foreignKeyViolationsAreRejected() throws Exception {
    assertThatThrownBy(() -> factWithVersion(F1, E1, "TRUSTED_USER"))
        .isInstanceOf(SQLException.class);
    assertThatThrownBy(() -> version(F1, 1, "TRUSTED_USER")).isInstanceOf(SQLException.class);
    entity(E1);
    assertThatThrownBy(
            () ->
                exec(
                    "INSERT INTO relations (id, subject_id, from_entity_id, to_entity_id, kind, trust_level, created_at) "
                        + "VALUES (?, 'owner', ?, ?, 'KNOWS', 'TRUSTED_USER', 1)",
                    R1,
                    E1,
                    E2))
        .isInstanceOf(SQLException.class);
    assertThatThrownBy(
            () ->
                exec(
                    "INSERT INTO fact_proposals (id, subject_id, entity_id, predicate, value, trust_level, source, "
                        + "status, created_at) VALUES (?, 'owner', ?, 'p', 'v', 'UNTRUSTED_EXTERNAL', 's', 'PENDING', 1)",
                    P1,
                    E2))
        .isInstanceOf(SQLException.class);
    // Deleting an entity that a fact still points at is rejected too.
    factWithVersion(F1, E1, "TRUSTED_USER");
    assertThatThrownBy(() -> exec("DELETE FROM entities WHERE id = ?", E1))
        .isInstanceOf(SQLException.class);
  }

  @Test
  void updateOfFactVersionsRaises() throws Exception {
    entity(E1);
    factWithVersion(F1, E1, "TRUSTED_USER");
    assertThatThrownBy(() -> exec("UPDATE fact_versions SET value = 'tampered'"))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining("append-only");
    assertThatThrownBy(() -> exec("UPDATE fact_versions SET retracted = TRUE"))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining("append-only");
    assertThat(query("SELECT value FROM fact_versions")).containsExactly(List.of("1990-01-02"));
  }

  @Test
  void aVersionCannotBeOverwrittenByReinsert() throws Exception {
    entity(E1);
    factWithVersion(F1, E1, "TRUSTED_USER");
    assertThatThrownBy(() -> version(F1, 1, "VERIFIED_SYSTEM")).isInstanceOf(SQLException.class);
    try {
      exec(
          "INSERT OR REPLACE INTO fact_versions (fact_id, version, value, trust_level, source, valid_from, created_at) "
              + "VALUES (?, 1, 'tampered', 'TRUSTED_USER', 'chat', 1, 1)",
          F1);
    } catch (SQLException expected) {
      // SQLite: rejected by trigger; PostgreSQL: syntax error
    }
    assertThat(query("SELECT value FROM fact_versions")).containsExactly(List.of("1990-01-02"));
  }

  @Test
  void aVersionRangeStartsAtOne() throws Exception {
    entity(E1);
    assertThatThrownBy(
            () ->
                tx(
                    c -> {
                      run(c, FACT_SQL, F1, E1, 0L, BIG);
                      run(c, VERSION_SQL, F1, 0L, "TRUSTED_USER", BIG, false, BIG);
                    }))
        .isInstanceOf(SQLException.class);
    factWithVersion(F1, E1, "TRUSTED_USER");
    assertThatThrownBy(() -> version(F1, -3, "TRUSTED_USER")).isInstanceOf(SQLException.class);
  }

  @Test
  void currentVersionMustReferenceAnExistingVersion() throws Exception {
    entity(E1);
    // fact without any version
    assertThatThrownBy(() -> tx(c -> run(c, FACT_SQL, F1, E1, 1L, BIG)))
        .isInstanceOf(SQLException.class);
    // current_version 2 with only version 1
    assertThatThrownBy(
            () ->
                tx(
                    c -> {
                      run(c, FACT_SQL, F1, E1, 2L, BIG);
                      run(c, VERSION_SQL, F1, 1L, "TRUSTED_USER", BIG, false, BIG);
                    }))
        .isInstanceOf(SQLException.class);
    assertThat(query("SELECT COUNT(*) FROM facts")).containsExactly(List.of(0L));
    // moving the pointer to a missing version is rejected at commit; to an existing one it works
    factWithVersion(F1, E1, "TRUSTED_USER");
    assertThatThrownBy(() -> tx(c -> run(c, "UPDATE facts SET current_version = 7")))
        .isInstanceOf(SQLException.class);
    tx(
        c -> {
          run(c, VERSION_SQL, F1, 2L, "TRUSTED_USER", BIG + 5, false, BIG + 6);
          run(c, "UPDATE facts SET current_version = 2");
        });
    assertThat(query("SELECT current_version FROM facts")).containsExactly(List.of(2L));
  }

  @Test
  void retractionIsATombstoneVersion() throws Exception {
    entity(E1);
    factWithVersion(F1, E1, "TRUSTED_USER");
    tx(
        c -> {
          run(c, VERSION_SQL, F1, 2L, "TRUSTED_USER", BIG + 10, true, BIG + 11);
          run(c, "UPDATE facts SET current_version = 2");
        });
    assertThat(
            query(
                "SELECT version, CASE WHEN retracted THEN 1 ELSE 0 END FROM fact_versions ORDER BY version"))
        .containsExactly(List.of(1L, 0L), List.of(2L, 1L));
    assertThat(query("SELECT COUNT(*) FROM fact_versions WHERE valid_from IS NOT NULL"))
        .containsExactly(List.of(2L));
  }

  @Test
  void validToColumnDoesNotExist() {
    assertThatThrownBy(() -> query("SELECT valid_to FROM fact_versions"))
        .isInstanceOf(SQLException.class);
  }

  @Test
  void nonNumericOrderingValuesAreRejectedOnBothEngines() throws Exception {
    entity(E1);
    factWithVersion(F1, E1, "TRUSTED_USER");
    assertThatThrownBy(() -> exec(rawVersion("'abc'", "1", "1"), F1)).isInstanceOf(SQLException.class);
    assertThatThrownBy(() -> exec(rawVersion("2", "'later'", "1"), F1)).isInstanceOf(SQLException.class);
    assertThatThrownBy(() -> exec(rawVersion("2", "1", "'now'"), F1)).isInstanceOf(SQLException.class);
    assertThatThrownBy(
            () ->
                tx(
                    c -> {
                      run(c, FACT_SQL.replace("?, 'owner', ?, 'birthday', ?, ?", "?, 'owner', ?, 'birthday', 'zzz', ?"), F2, E1, BIG);
                    }))
        .isInstanceOf(SQLException.class);
    assertThatThrownBy(() -> exec("INSERT INTO entities (id, subject_id, kind, name, created_at) VALUES ('X', 'o', 'k', 'n', 'yesterday')"))
        .isInstanceOf(SQLException.class);
    assertThat(query("SELECT COUNT(*) FROM fact_versions")).containsExactly(List.of(1L));
  }

  static String rawVersion(String version, String validFrom, String createdAt) {
    return "INSERT INTO fact_versions (fact_id, version, value, trust_level, source, valid_from, "
        + "retracted, created_at) VALUES (?, "
        + version + ", 'v', 'TRUSTED_USER', 'chat', " + validFrom + ", FALSE, " + createdAt + ")";
  }

  @Test
  void untrustedVersionIsRejectedByTheSchemaItself() throws Exception {
    entity(E1);
    assertThatThrownBy(() -> factWithVersion(F1, E1, "UNTRUSTED_EXTERNAL")).isInstanceOf(SQLException.class);
    assertThat(query("SELECT COUNT(*) FROM fact_versions")).containsExactly(List.of(0L));
  }

  @Test
  void badEnumValuesAreRejected() throws Exception {
    entity(E1);
    assertThatThrownBy(
            () ->
                exec(
                    "INSERT INTO fact_proposals (id, subject_id, entity_id, predicate, value, trust_level, source, "
                        + "status, created_at) VALUES (?, 'owner', ?, 'p', 'v', 'UNTRUSTED_EXTERNAL', 's', 'BOGUS', 1)",
                    P1,
                    E1))
        .isInstanceOf(SQLException.class);
    assertThatThrownBy(
            () ->
                exec(
                    "INSERT INTO fact_proposals (id, subject_id, entity_id, predicate, value, trust_level, source, "
                        + "status, created_at) VALUES (?, 'owner', ?, 'p', 'v', 'BOGUS', 's', 'PENDING', 1)",
                    P1,
                    E1))
        .isInstanceOf(SQLException.class);
  }
}
