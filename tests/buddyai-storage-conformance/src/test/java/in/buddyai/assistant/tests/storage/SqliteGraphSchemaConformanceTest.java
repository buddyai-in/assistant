package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.sql.SQLException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SqliteGraphSchemaConformanceTest extends GraphSchemaConformanceTest {

  private Path dir;
  private StorageRuntime runtime;

  @BeforeEach
  void setUp() throws Exception {
    dir = Files.createTempDirectory("buddyai-graph-");
    runtime =
        DataSourceFactory.open(
            StorageProfile.sqlite(dir.resolve("data").resolve("buddyai.db"), VecLibrary.locate()));
    new FlywayRunner(runtime.writeDataSource(), FlywayRunner.Dialect.SQLITE).migrate();
  }

  @AfterEach
  void tearDown() throws Exception {
    runtime.close();
    try (Stream<Path> files = Files.walk(dir)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Override
  StorageRuntime runtime() {
    return runtime;
  }

  /** SQLite is dynamically typed: fractional and blob values must not slip into integer columns. */
  @Test
  void fractionalAndBlobOrderingValuesAreRejected() throws Exception {
    entity(E1);
    factWithVersion(F1, E1, "TRUSTED_USER");
    assertThatThrownBy(() -> exec(rawVersion("2.5", "1", "1"), F1)).isInstanceOf(SQLException.class);
    assertThatThrownBy(() -> exec(rawVersion("2", "X'00'", "1"), F1)).isInstanceOf(SQLException.class);
    assertThatThrownBy(() -> exec(rawVersion("2", "1", "1.5"), F1)).isInstanceOf(SQLException.class);
    assertThatThrownBy(
            () ->
                exec(
                    "INSERT INTO fact_versions (fact_id, version, value, trust_level, source, valid_from, retracted, created_at) "
                        + "VALUES (?, 2, 'v', 'TRUSTED_USER', 'chat', 1, 'yes', 1)",
                    F1))
        .isInstanceOf(SQLException.class);
  }

  /** The type triggers (not an incidental FK failure) are what reject these values. */
  @Test
  void typeTriggersReportTheirOwnReason() throws Exception {
    entity(E1);
    factWithVersion(F1, E1, "TRUSTED_USER");
    assertThatThrownBy(() -> exec(rawVersion("'abc'", "1", "1"), F1))
        .hasMessageContaining("must be an integer");
    assertThatThrownBy(() -> exec(rawVersion("2", "'later'", "1"), F1))
        .hasMessageContaining("must be an integer");
    assertThatThrownBy(() -> exec("UPDATE facts SET current_version = 'zzz'"))
        .hasMessageContaining("must be an integer");
    assertThatThrownBy(
            () ->
                exec(
                    "INSERT INTO facts (id, subject_id, entity_id, predicate, current_version, created_at) "
                        + "VALUES (?, 'o', ?, 'p', 'zzz', 1)",
                    F2,
                    E1))
        .hasMessageContaining("must be an integer");
  }
}
