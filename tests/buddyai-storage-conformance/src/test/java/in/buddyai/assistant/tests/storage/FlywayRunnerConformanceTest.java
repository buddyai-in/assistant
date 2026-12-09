package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.FlywayRunner.Dialect;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** CP-P1-07: {@link FlywayRunner} on both engines (ADR-006 section 3), against fixture migrations. */
abstract class FlywayRunnerConformanceTest {

  static final String FIXTURE_ROOT = "classpath:runner-fixtures";

  abstract DataSource dataSource() throws Exception;

  abstract Dialect dialect();

  private FlywayRunner runner(String root) throws Exception {
    return new FlywayRunner(dataSource(), dialect(), root);
  }

  @Test
  void moduleOrderIsAuditThenMemoryAndLocationsFollowAdr006() {
    assertThat(FlywayRunner.MODULES).containsExactly("audit", "memory");
    assertThat(FlywayRunner.location("classpath:db/migration", "audit", Dialect.SQLITE))
        .isEqualTo("classpath:db/migration/audit/sqlite");
    assertThat(FlywayRunner.location("classpath:db/migration", "memory", Dialect.POSTGRESQL))
        .isEqualTo("classpath:db/migration/memory/postgresql");
  }

  @Test
  void auditAndMemoryMigrationsApplyOnEmptyDatabaseWithOneHistoryTableEach() throws Exception {
    int applied = runner(FIXTURE_ROOT).migrate();

    assertThat(applied).isEqualTo(2);
    assertThat(count("fx_audit")).isZero();
    assertThat(count("fx_memory")).isZero();
    assertThat(count("flyway_history_audit WHERE type = 'SQL'")).isEqualTo(1);
    assertThat(count("flyway_history_memory WHERE type = 'SQL'")).isEqualTo(1);
    // Audit runs first on the empty schema: no baseline. Memory finds audit's tables: baseline
    // at version 0 only, so its V1 still runs (checked above).
    assertThat(count("flyway_history_audit WHERE type = 'BASELINE'")).isZero();
    assertThat(count("flyway_history_memory WHERE type = 'BASELINE' AND version = '0'"))
        .isEqualTo(1);
  }

  @Test
  void nonEmptyDatabaseWithoutHistoryStillAppliesEveryV1() throws Exception {
    try (Connection c = dataSource().getConnection();
        Statement st = c.createStatement()) {
      st.execute("CREATE TABLE fx_preexisting (id VARCHAR(26) NOT NULL PRIMARY KEY)");
    }

    assertThat(runner(FIXTURE_ROOT).migrate()).isEqualTo(2);
    assertThat(count("fx_audit")).isZero();
    assertThat(count("fx_memory")).isZero();
  }

  @Test
  void secondRunIsNoOp() throws Exception {
    runner(FIXTURE_ROOT).migrate();

    assertThat(runner(FIXTURE_ROOT).migrate()).isZero();
    assertThat(count("flyway_history_audit WHERE type = 'SQL'")).isEqualTo(1);
    assertThat(count("flyway_history_memory WHERE type = 'SQL'")).isEqualTo(1);
  }

  @Test
  void editedAppliedMigrationFailsStartup(@TempDir Path tmp) throws Exception {
    copyFixtures(tmp);
    String root = "filesystem:" + tmp.toAbsolutePath();
    runner(root).migrate();

    Path audit = tmp.resolve("audit").resolve(dialect().folder()).resolve("V1__fixture.sql");
    Files.writeString(audit, Files.readString(audit) + "-- edited after apply\n");

    assertThatThrownBy(() -> runner(root).migrate()).isInstanceOf(FlywayException.class);
  }

  // ---- helpers ----

  private long count(String tableAndWhere) throws Exception {
    try (Connection c = dataSource().getConnection();
        Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + tableAndWhere)) {
      rs.next();
      return rs.getLong(1);
    } catch (SQLException e) {
      throw new AssertionError("query failed: " + tableAndWhere, e);
    }
  }

  private void copyFixtures(Path target) throws IOException {
    Path source = Path.of("src/test/resources/runner-fixtures");
    for (String module : List.of("audit", "memory")) {
      Path dir = target.resolve(module).resolve(dialect().folder());
      Files.createDirectories(dir);
      Files.copy(
          source.resolve(module).resolve(dialect().folder()).resolve("V1__fixture.sql"),
          dir.resolve("V1__fixture.sql"),
          StandardCopyOption.REPLACE_EXISTING);
    }
  }
}
