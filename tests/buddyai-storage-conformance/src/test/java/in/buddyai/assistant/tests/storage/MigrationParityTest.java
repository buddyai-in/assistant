package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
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

  @Test
  void everyMigrationExistsInBothDialectFolders() throws Exception {
    Set<String> sqlite = migrationNames("sqlite");
    Set<String> postgres = migrationNames("postgresql");
    assertThat(sqlite).isNotEmpty();
    assertThat(sqlite).isEqualTo(postgres);
  }

  @Test
  void migratedSchemasAreEquivalentOnBothEngines() throws Exception {
    List<String> diff = diff("db/migration");
    assertThat(diff).as("schema differences between sqlite and postgresql").isEmpty();
  }

  @Test
  void divergingFixtureMigrationIsDetected() throws Exception {
    List<String> diff = diff("parity-fixtures/diverging");
    assertThat(diff)
        .anySatisfy(d -> assertThat(d).contains("approvals.consumed_at").contains("type"))
        .anySatisfy(d -> assertThat(d).contains("approvals.note").contains("missing"))
        .anySatisfy(d -> assertThat(d).contains("index").contains("approvals(consumed_at)"));
  }

  private static List<String> diff(String root) throws Exception {
    try (SqliteFixture sqlite = new SqliteFixture(root);
        PostgresFixture pg =
            new PostgresFixture(
                container.createDatabase(), container.username(), container.password(), root)) {
      sqlite.migrate();
      pg.migrate();
      try (Connection s = sqlite.open();
          Connection p = pg.open()) {
        return SchemaModel.ofSqlite(s).diff(SchemaModel.ofPostgres(p));
      }
    }
  }

  private static Set<String> migrationNames(String dialect) throws IOException, URISyntaxException {
    var url = MigrationParityTest.class.getClassLoader().getResource("db/migration/" + dialect);
    assertThat(url).as("migration folder for " + dialect).isNotNull();
    Path dir = Paths.get(url.toURI());
    try (Stream<Path> files = Files.list(dir)) {
      Set<String> names = new TreeSet<>();
      files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".sql")).forEach(names::add);
      return names;
    }
  }
}
