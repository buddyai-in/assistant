package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

class SqliteChainVerifierConformanceTest extends ChainVerifierConformanceTest {

  private Path dir;
  private StorageRuntime runtime;

  @BeforeEach
  void setUp() throws Exception {
    dir = Files.createTempDirectory("buddyai-chainverify-");
    runtime =
        DataSourceFactory.open(
            StorageProfile.sqlite(dir.resolve("data").resolve("buddyai.db"), VecLibrary.locate()));
    new FlywayRunner(runtime.writeDataSource(), FlywayRunner.Dialect.SQLITE).migrate();
    openLog();
  }

  @AfterEach
  void tearDown() throws Exception {
    closeQueue();
    runtime.close();
    try (Stream<Path> files = Files.walk(dir)) {
      files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  @Override
  StorageRuntime runtime() {
    return runtime;
  }

  @Override
  SQLDialect jooqDialect() {
    return SQLDialect.SQLITE;
  }

  @Override
  void dropAppendOnlyProtections(Connection c) throws Exception {
    List<String> names = new ArrayList<>();
    try (Statement st = c.createStatement();
        ResultSet rs =
            st.executeQuery(
                "SELECT name FROM sqlite_master WHERE type = 'trigger' AND tbl_name IN"
                    + " ('audit_events', 'audit_chain_head')")) {
      while (rs.next()) {
        names.add(rs.getString(1));
      }
    }
    try (Statement st = c.createStatement()) {
      for (String n : names) {
        st.execute("DROP TRIGGER " + n);
      }
    }
  }
}
