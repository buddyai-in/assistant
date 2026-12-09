package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** ADR-004: each migration version exists in both dialect folders under the same file name. */
class MigrationParityTest {

  @Test
  void everyMigrationExistsInBothDialectFolders() throws Exception {
    Set<String> sqlite = migrationNames("sqlite");
    Set<String> postgres = migrationNames("postgresql");
    assertThat(sqlite).isNotEmpty();
    assertThat(sqlite).isEqualTo(postgres);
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
