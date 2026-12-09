package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.FlywayRunner.Dialect;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

class SqliteFlywayRunnerConformanceTest extends FlywayRunnerConformanceTest {

  @TempDir Path dir;
  private SQLiteDataSource ds;

  @BeforeEach
  void setUp() {
    ds = new SQLiteDataSource();
    ds.setUrl("jdbc:sqlite:" + dir.resolve("runner.db").toAbsolutePath());
  }

  @Override
  DataSource dataSource() {
    return ds;
  }

  @Override
  Dialect dialect() {
    return Dialect.SQLITE;
  }
}
