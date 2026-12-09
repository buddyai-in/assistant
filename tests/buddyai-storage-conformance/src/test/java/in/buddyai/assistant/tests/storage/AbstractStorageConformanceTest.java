package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Engine-independent conformance tests (ADR-004). Each concrete subclass supplies a
 * {@link StorageFixture}; every test here therefore runs once per engine. P1+ storage features
 * add tests to this class (or further abstract classes) and must pass on both engines.
 */
abstract class AbstractStorageConformanceTest {

  /** The fixture for the engine under test, migrated and empty at the start of each test. */
  abstract StorageFixture fixture();

  /** 26-character id, the ULID length used by both engines (ADR-004). */
  static String id(String label) {
    return (label + "00000000000000000000000000").substring(0, 26);
  }

  @Test
  void migrationApplies() throws Exception {
    StorageFixture f = fixture();
    try (Connection c = f.open();
        PreparedStatement ps =
            c.prepareStatement(
                "SELECT version, success FROM flyway_schema_history WHERE version IS NOT NULL");
        ResultSet rs = ps.executeQuery()) {
      assertThat(rs.next()).isTrue();
      assertThat(rs.getString("version")).isEqualTo("1");
      assertThat(rs.getBoolean("success")).isTrue();
      assertThat(rs.next()).isFalse();
    }
    // The schema created by V1 is usable.
    try (Connection c = f.open();
        PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM docs");
        ResultSet rs = ps.executeQuery()) {
      assertThat(rs.next()).isTrue();
      assertThat(rs.getLong(1)).isZero();
    }
  }

  @Test
  void fullTextSearchReturnsRankedMatch() throws Exception {
    StorageFixture f = fixture();
    try (Connection c = f.open()) {
      insertDoc(c, id("d1"), "the cat sat on the mat");
      insertDoc(c, id("d2"), "dogs bark loudly at night");
      insertDoc(c, id("d3"), "cat cat cat chased another cat around");
      List<String> ranked = queryIds(c, f.ftsQuerySql(), "cat");
      assertThat(ranked).hasSize(2);
      // d3 mentions the term far more often than d1, so it ranks first on both engines.
      assertThat(ranked).containsExactly(id("d3"), id("d1"));
    }
  }

  @Test
  void vectorKnnReturnsNearestRow() throws Exception {
    StorageFixture f = fixture();
    try (Connection c = f.open()) {
      insertVector(c, f, id("v1"), "[1,0,0]");
      insertVector(c, f, id("v2"), "[0,1,0]");
      insertVector(c, f, id("v3"), "[0,0,1]");
      List<String> nearest = queryIds(c, f.knnSql(2), "[0.9,0.1,0]");
      assertThat(nearest).hasSize(2);
      assertThat(nearest.get(0)).isEqualTo(id("v1"));
      assertThat(nearest.get(1)).isEqualTo(id("v2"));
    }
  }

  @Test
  void conditionalUpdateConsumeSucceedsExactlyOnceUnderTwoConcurrentAttempts() throws Exception {
    StorageFixture f = fixture();
    String approval = id("a1");
    try (Connection c = f.open();
        PreparedStatement ps = c.prepareStatement("INSERT INTO approvals(id) VALUES (?)")) {
      ps.setString(1, approval);
      ps.executeUpdate();
    }

    CyclicBarrier start = new CyclicBarrier(2);
    Callable<Integer> attempt =
        () -> {
          try (Connection c = f.open();
              PreparedStatement ps =
                  c.prepareStatement(
                      "UPDATE approvals SET consumed_at = ? WHERE id = ? AND consumed_at IS NULL")) {
            ps.setLong(1, System.currentTimeMillis());
            ps.setString(2, approval);
            start.await(10, TimeUnit.SECONDS);
            return ps.executeUpdate();
          }
        };

    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> a = pool.submit(attempt);
      Future<Integer> b = pool.submit(attempt);
      int total = a.get(30, TimeUnit.SECONDS) + b.get(30, TimeUnit.SECONDS);
      assertThat(total).as("rows affected across both attempts").isEqualTo(1);
    } finally {
      pool.shutdownNow();
    }
  }

  // ---- helpers ----

  private static void insertDoc(Connection c, String id, String body) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement("INSERT INTO docs(id, body) VALUES (?, ?)")) {
      ps.setString(1, id);
      ps.setString(2, body);
      ps.executeUpdate();
    }
  }

  private static void insertVector(Connection c, StorageFixture f, String id, String vector)
      throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(f.insertVectorSql())) {
      ps.setString(1, id);
      ps.setString(2, vector);
      ps.executeUpdate();
    }
  }

  private static List<String> queryIds(Connection c, String sql, String param)
      throws SQLException {
    List<String> ids = new ArrayList<>();
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      ps.setString(1, param);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          ids.add(rs.getString(1).trim());
        }
      }
    }
    return ids;
  }
}
