package in.buddyai.assistant.core.audit;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.core.audit.db.Tables;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

/** CP-P1-02: jOOQ classes are generated from this module's SQLite migrations (no Docker) and work on SQLite. */
class GeneratedJooqTest {

  @Test
  void generatedTableMatchesTheSqliteMigration() throws Exception {
    String ddl;
    try (var in = getClass().getResourceAsStream("/db/migration/audit/sqlite/V1__audit_schema.sql")) {
      assertThat(in).as("audit migration on the classpath").isNotNull();
      ddl = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:")) {
      try (Statement s = c.createStatement()) {
        s.executeUpdate(ddl);
      }
      DSLContext dsl = DSL.using(c, SQLDialect.SQLITE);
      assertThat(Tables.AUDIT_EVENTS.getName()).isEqualToIgnoringCase("audit_events");
      assertThat(dsl.selectCount().from(Tables.AUDIT_EVENTS).fetchOne(0, int.class)).isZero();
      assertThat(Tables.AUDIT_EVENTS.EVENT_ID.getName()).isEqualToIgnoringCase("event_id");
      assertThat(Tables.AUDIT_EVENTS.SEQ.getType()).isEqualTo(Long.class);
      assertThat(Tables.AUDIT_CHAIN_HEAD).isNotNull();
      assertThat(Tables.AUDIT_ANCHORS).isNotNull();
      assertThat(Tables.SUBJECT_KEYS).isNotNull();
    }
  }
}
