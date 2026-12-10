package in.buddyai.assistant.core.audit.chain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.LockdownSwitch;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

/** An unfinished verification is neither success nor tampering: no lockdown, no incident. */
class ChainVerifierInconclusiveTest {

  private record SqliteRuntime(DataSource ds) implements StorageRuntime {
    @Override
    public Engine engine() {
      return Engine.SQLITE;
    }

    @Override
    public DataSource writeDataSource() {
      return ds;
    }

    @Override
    public DataSource readDataSource() {
      return ds;
    }

    @Override
    public void close() {}
  }

  @Test
  void hittingThePassLimitThrowsWithoutLockdownOrIncident(@TempDir Path dir) throws Exception {
    var ds = new SQLiteDataSource();
    ds.setUrl("jdbc:sqlite:" + dir.resolve("audit.db").toAbsolutePath());
    new FlywayRunner(ds, FlywayRunner.Dialect.SQLITE).migrate();
    try (Connection c = ds.getConnection();
        Statement st = c.createStatement()) {
      List<String> triggers = new ArrayList<>();
      try (ResultSet rs =
          st.executeQuery(
              "SELECT name FROM sqlite_master WHERE type = 'trigger' AND tbl_name = 'audit_chain_head'")) {
        while (rs.next()) {
          triggers.add(rs.getString(1));
        }
      }
      for (String t : triggers) {
        st.execute("DROP TRIGGER " + t);
      }
      // The head is ahead of the (empty) record table: the first pass must re-stream, and one pass
      // is all it gets.
      st.execute("UPDATE audit_chain_head SET seq = 5 WHERE id = 1");
    }
    var lockdown = new LockdownSwitch();
    Path incidents = dir.resolve("integrity").resolve("incidents.jsonl");
    var log = new IncidentLog(incidents, InstantSource.fixed(Instant.parse("2026-12-10T10:00:00Z")), new SecureRandom());
    var verifier = new ChainVerifier(new SqliteRuntime(ds), lockdown, log, 1);

    assertThatThrownBy(verifier::verifyFull)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("not concluded");
    assertThat(lockdown.isLockedDown()).isFalse();
    assertThat(incidents).doesNotExist();
  }
}
