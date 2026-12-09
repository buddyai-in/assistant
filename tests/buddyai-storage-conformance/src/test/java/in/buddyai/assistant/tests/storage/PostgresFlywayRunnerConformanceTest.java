package in.buddyai.assistant.tests.storage;

import in.buddyai.assistant.core.storage.FlywayRunner.Dialect;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.postgresql.ds.PGSimpleDataSource;

class PostgresFlywayRunnerConformanceTest extends FlywayRunnerConformanceTest {

  private static PostgresContainerHolder container;
  private PGSimpleDataSource ds;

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

  @BeforeEach
  void setUp() throws Exception {
    ds = new PGSimpleDataSource();
    ds.setUrl(container.createDatabase());
    ds.setUser(container.username());
    ds.setPassword(container.password());
  }

  @Override
  DataSource dataSource() {
    return ds;
  }

  @Override
  Dialect dialect() {
    return Dialect.POSTGRESQL;
  }
}
