package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import in.buddyai.assistant.core.memory.Chunk;
import in.buddyai.assistant.core.memory.ChunkRepository;
import in.buddyai.assistant.core.memory.NeverLogContentException;
import in.buddyai.assistant.core.memory.VisibilityScope;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

/** CP-P1-08: memory_chunks and ChunkRepository behave the same on both engines (ADR-004, ADR-006). */
abstract class ChunkConformanceTest {

  static final String ID = "01HZX0000000000000000000AA";

  /** Migrated (through FlywayRunner) runtime of the engine under test. */
  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  static Chunk.Builder chunk(String id) {
    return Chunk.builder()
        .id(id)
        .subjectId("owner")
        .source("chat")
        .originEventId("01HZX0000000000000000000BB")
        .content("Meeting with Asha on Friday, आशा")
        .searchText("meeting with asha on friday आशा")
        .trustLevel(TrustLevel.UNTRUSTED_EXTERNAL)
        .privacyClass(PrivacyClass.LOCAL_ONLY)
        .visibilityScope(VisibilityScope.HOUSEHOLD)
        .modelId("intfloat/multilingual-e5-small")
        // beyond 32 bits: epoch millis must be BIGINT
        .observedAt(Instant.ofEpochMilli(4_102_444_800_123L))
        .createdAt(Instant.ofEpochMilli(1_765_360_800_456L));
  }

  private <T> T withDsl(Function<DSLContext, T> f) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      return f.apply(DSL.using(c, jooqDialect()));
    }
  }

  @Test
  void roundTripIsEqual() throws Exception {
    Chunk written = chunk(ID).build();
    Chunk read =
        withDsl(
            dsl -> {
              ChunkRepository repo = new ChunkRepository(dsl);
              repo.insert(written);
              return repo.findById(ID).orElseThrow();
            });
    assertThat(read).isEqualTo(written);
  }

  @Test
  void optionalColumnsRoundTripAsNull() throws Exception {
    Chunk written = chunk(ID).originEventId(null).modelId(null).build();
    Chunk read =
        withDsl(
            dsl -> {
              ChunkRepository repo = new ChunkRepository(dsl);
              repo.insert(written);
              return repo.findById(ID).orElseThrow();
            });
    assertThat(read).isEqualTo(written);
  }

  @Test
  void unknownIdIsEmptyAndDeleteReportsRows() throws Exception {
    withDsl(
        dsl -> {
          ChunkRepository repo = new ChunkRepository(dsl);
          assertThat(repo.findById(ID)).isEmpty();
          repo.insert(chunk(ID).build());
          assertThat(repo.delete(ID)).isEqualTo(1);
          assertThat(repo.delete(ID)).isZero();
          assertThat(repo.findById(ID)).isEmpty();
          return null;
        });
  }

  @Test
  void duplicateIdIsRejected() throws Exception {
    withDsl(
        dsl -> {
          ChunkRepository repo = new ChunkRepository(dsl);
          repo.insert(chunk(ID).build());
          assertThatThrownBy(() -> repo.insert(chunk(ID).build()))
              .isInstanceOf(org.jooq.exception.DataAccessException.class);
          return null;
        });
  }

  @Test
  void badEnumValuesAreRejectedByCheckConstraints() throws Exception {
    for (String column : new String[] {"trust_level", "privacy_class", "visibility_scope"}) {
      assertThatThrownBy(() -> rawInsert(column, "BOGUS"))
          .as("CHECK on " + column)
          .isInstanceOf(SQLException.class);
    }
    // NEVER_LOG is not a storable privacy class either (ADR-006 section 4).
    assertThatThrownBy(() -> rawInsert("privacy_class", "NEVER_LOG"))
        .isInstanceOf(SQLException.class);
    // Control: the same helper accepts valid values.
    rawInsert("privacy_class", "LOCAL_ONLY");
    assertThat(count()).isEqualTo(1);
  }

  @Test
  void neverLogChunkThrowsAndWritesNoRow() throws Exception {
    assertThatThrownBy(
            () ->
                withDsl(
                    dsl -> {
                      new ChunkRepository(dsl)
                          .insert(chunk(ID).privacyClass(PrivacyClass.NEVER_LOG).build());
                      return null;
                    }))
        .isInstanceOf(NeverLogContentException.class);
    assertThat(count()).isZero();
  }

  @Test
  void migrationsAreRecordedUnderTheMemoryHistoryTable() throws Exception {
    try (Connection c = runtime().writeDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "SELECT COUNT(*) FROM "
                    + FlywayRunner.historyTable("memory")
                    + " WHERE type = 'SQL'")) {
      rs.next();
      assertThat(rs.getLong(1)).isGreaterThanOrEqualTo(1);
    }
  }

  private long count() throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM memory_chunks")) {
      rs.next();
      return rs.getLong(1);
    }
  }

  /** Inserts a row through plain JDBC with one enum column overridden. */
  private void rawInsert(String column, String value) throws SQLException {
    String trust = column.equals("trust_level") ? value : "TRUSTED_USER";
    String privacy = column.equals("privacy_class") ? value : "CLOUD_OK";
    String scope = column.equals("visibility_scope") ? value : "OWNER";
    try (Connection c = runtime().writeDataSource().getConnection();
        PreparedStatement ps =
            c.prepareStatement(
                "INSERT INTO memory_chunks (id, subject_id, source, content, search_text, trust_level, "
                    + "privacy_class, visibility_scope, observed_at, created_at) "
                    + "VALUES (?, 'owner', 'chat', 'x', 'x', ?, ?, ?, 1, 1)")) {
      ps.setString(1, ID);
      ps.setString(2, trust);
      ps.setString(3, privacy);
      ps.setString(4, scope);
      ps.executeUpdate();
    }
  }
}
