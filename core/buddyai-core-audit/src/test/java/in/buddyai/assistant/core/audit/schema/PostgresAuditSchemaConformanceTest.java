package in.buddyai.assistant.core.audit.schema;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.core.storage.FlywayRunner.Dialect;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

class PostgresAuditSchemaConformanceTest extends AuditSchemaConformanceTest {

  private PGSimpleDataSource ds;

  @BeforeEach
  void setUp() throws Exception {
    PostgresContainerHolder.startOrSkip();
    ds = new PGSimpleDataSource();
    ds.setUrl(PostgresContainerHolder.createDatabase());
    ds.setUser(PostgresContainerHolder.username());
    ds.setPassword(PostgresContainerHolder.password());
  }

  @Override
  DataSource dataSource() {
    return ds;
  }

  @Override
  Dialect dialect() {
    return Dialect.POSTGRESQL;
  }

  @Test
  void truncateOfAppendOnlyTablesIsRejected() throws Exception {
    migrate();
    try (Connection c = open();
        Statement st = c.createStatement()) {
      assertThatThrownBy(() -> st.execute("TRUNCATE audit_events"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("append-only");
      assertThatThrownBy(() -> st.execute("TRUNCATE audit_anchors")).isInstanceOf(SQLException.class);
    }
  }
}
