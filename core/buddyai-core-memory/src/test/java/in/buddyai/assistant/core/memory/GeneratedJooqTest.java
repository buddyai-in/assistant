package in.buddyai.assistant.core.memory;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.core.memory.db.Tables;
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
    try (var in = getClass().getResourceAsStream("/db/migration/memory/sqlite/V1__placeholder.sql")) {
      assertThat(in).as("placeholder migration on the classpath").isNotNull();
      ddl = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:")) {
      try (Statement s = c.createStatement()) {
        s.executeUpdate(ddl);
      }
      DSLContext dsl = DSL.using(c, SQLDialect.SQLITE);
      assertThat(Tables.MEMORY_CHUNKS.getName()).isEqualToIgnoringCase("memory_chunks");
      assertThat(dsl.selectCount().from(Tables.MEMORY_CHUNKS).fetchOne(0, int.class)).isZero();
      assertThat(Tables.MEMORY_CHUNKS.ID.getName()).isEqualToIgnoringCase("id");
    }
  }
}
