package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.core.storage.FlywayRunner;
import java.sql.Connection;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * ADR-004 / XQ-P0-08: each migration exists in both dialect folders, and the schemas the two
 * engines end up with are equivalent (tables, columns with normalized types, nullability, primary
 * keys, and the b-tree indexes that matter; full-text and vector structures are matched by kind).
 */
class MigrationParityTest {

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

  /** The root the production FlywayRunner reads: the real audit and memory module folders. */
  private static final String REAL_ROOT = "db/migration";

  private static final String SMOKE_ROOT = "conformance-fixtures/smoke";

  @Test
  void realAuditAndMemoryFoldersHaveTheSameVersionSetPerDialect() {
    assertThat(MigrationVersions.gaps(REAL_ROOT, FlywayRunner.MODULES)).isEmpty();
  }

  @Test
  void fixtureWhereOneDialectMissesAVersionIsDetected() {
    assertThat(MigrationVersions.gaps("parity-fixtures/missing-version", FlywayRunner.MODULES))
        .containsExactly("audit: V2 missing for postgresql");
  }

  @Test
  void consistentFixtureHasNoGaps() {
    assertThat(MigrationVersions.gaps("parity-fixtures/consistent", FlywayRunner.MODULES)).isEmpty();
  }

  @Test
  void realMigrationsProduceEquivalentSchemasOnBothEngines() throws Exception {
    assertThat(diff(REAL_ROOT, true)).as("schema differences between sqlite and postgresql").isEmpty();
  }

  @Test
  void smokeSchemasAreEquivalentOnBothEngines() throws Exception {
    assertThat(diff(SMOKE_ROOT, false)).isEmpty();
  }

  @Test
  void divergingFixtureMigrationIsDetected() throws Exception {
    List<String> diff = diff("parity-fixtures/diverging", false);
    assertThat(diff)
        .anySatisfy(d -> assertThat(d).contains("approvals.consumed_at").contains("type"))
        .anySatisfy(d -> assertThat(d).contains("approvals.note").contains("missing"))
        .anySatisfy(d -> assertThat(d).contains("index").contains("approvals(consumed_at)"));
  }

  /** {@code runner}: migrate through {@link FlywayRunner} (per-module layout) instead of one flat folder. */
  private static List<String> diff(String root, boolean runner) throws Exception {
    try (SqliteFixture sqlite = new SqliteFixture(root, runner);
        PostgresFixture pg =
            new PostgresFixture(
                container.createDatabase(), container.username(), container.password(), root, runner)) {
      sqlite.migrate();
      pg.migrate();
      try (Connection s = sqlite.open();
          Connection p = pg.open()) {
        return SchemaModel.ofSqlite(s).diff(SchemaModel.ofPostgres(p));
      }
    }
  }
}
