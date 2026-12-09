package in.buddyai.assistant.core.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

/** CP-P1-02: the storage libraries named in ADR-006 section 1 are on core-storage's compile classpath. */
class StorageLibrariesTest {

  @Test
  void jooqFlywaySqliteHikariAndPostgresDriverAreAvailable() throws Exception {
    assertThat(Class.forName("org.postgresql.Driver")).isNotNull();
    assertThat(Class.forName("com.zaxxer.hikari.HikariDataSource")).isNotNull();
    assertThat(Flyway.configure()).isNotNull();
    try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:")) {
      assertThat(DSL.using(c, SQLDialect.SQLITE).fetchValue("select 1")).isEqualTo(1);
    }
  }
}
