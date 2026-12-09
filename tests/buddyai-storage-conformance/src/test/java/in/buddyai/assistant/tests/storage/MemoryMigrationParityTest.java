package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * CP-P1-08: the real memory migrations (from the core-memory jar) give the same logical schema on
 * both engines. XQ-P1-01 generalises this to every module folder.
 */
class MemoryMigrationParityTest {

  private static PostgresContainerHolder container;

  @BeforeAll
  static void start() {
    container = PostgresContainerHolder.startOrSkip();
  }

  @AfterAll
  static void stop() {
    if (container != null) {
      container.close();
    }
  }

  @Test
  void memoryModuleSchemaIsEquivalentOnBothEngines() throws Exception {
    try (SqliteFixture sqlite = new SqliteFixture("db/migration/memory");
        PostgresFixture pg =
            new PostgresFixture(
                container.createDatabase(),
                container.username(),
                container.password(),
                "db/migration/memory")) {
      sqlite.migrate();
      pg.migrate();
      try (Connection s = sqlite.open();
          Connection p = pg.open()) {
        List<String> diff = SchemaModel.ofSqlite(s).diff(SchemaModel.ofPostgres(p));
        assertThat(diff).as("schema differences between sqlite and postgresql").isEmpty();
      }
    }
  }
}
