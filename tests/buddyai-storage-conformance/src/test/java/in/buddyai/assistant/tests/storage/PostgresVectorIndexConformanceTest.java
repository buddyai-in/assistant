package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.DataSourceFactory;
import in.buddyai.assistant.core.storage.FlywayRunner;
import in.buddyai.assistant.core.storage.StorageProfile;
import in.buddyai.assistant.core.storage.StorageRuntime;
import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.core.memory.VectorIndex;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Random;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

/** Skipped without Docker unless BUDDYAI_REQUIRE_POSTGRES=true. */
class PostgresVectorIndexConformanceTest extends VectorIndexConformanceTest {

  private static PostgresContainerHolder container;
  private StorageRuntime runtime;

  @BeforeAll
  static void startContainer() {
    container = PostgresContainerHolder.startOrSkip();
  }

  @AfterAll
  static void stopContainer() {
    if (container != null) {
      container.close();
    }
  }

  @BeforeEach
  void setUp() throws Exception {
    runtime =
        DataSourceFactory.open(
            new StorageProfile.PostgreSql(
                container.createDatabase(), container.username(), container.password(), 4));
    new FlywayRunner(runtime.writeDataSource(), FlywayRunner.Dialect.POSTGRESQL).migrate();
  }

  @AfterEach
  void tearDown() {
    if (runtime != null) {
      runtime.close();
    }
  }

  @Override
  StorageRuntime runtime() {
    return runtime;
  }

  @Override
  SQLDialect jooqDialect() {
    return SQLDialect.POSTGRES;
  }

  /** hnsw.ef_search must not leak onto the pooled connection after a knn. */
  @Test
  void knnDoesNotLeakEfSearchToTheConnection() throws Exception {
    for (int round = 0; round < 3; round++) {
      try (Connection c = runtime.writeDataSource().getConnection()) {
        new VectorIndex(DSL.using(c, SQLDialect.POSTGRES)).knn(vec(new Random(round)), 50);
      }
      try (Connection c = runtime.writeDataSource().getConnection();
          Statement st = c.createStatement();
          ResultSet rs = st.executeQuery("SHOW hnsw.ef_search")) {
        rs.next();
        assertThat(rs.getString(1)).isEqualTo("40");
      }
    }
  }
}
