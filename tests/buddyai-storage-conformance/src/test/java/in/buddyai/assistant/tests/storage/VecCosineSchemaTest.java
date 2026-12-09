package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * CP-P1-08 review: a vec0 column declared with {@code distance_metric=cosine} is parsed by
 * {@link SchemaModel} (the column is not dropped), and sqlite-vec really ranks by cosine.
 */
class VecCosineSchemaTest {

  @Test
  void cosineDeclarationIsParsedAndUsed() throws Exception {
    try (SqliteFixture sqlite = new SqliteFixture();
        Connection c = sqlite.open()) {
      try (Statement st = c.createStatement()) {
        st.execute(
            "CREATE VIRTUAL TABLE cos_vectors USING vec0("
                + "chunk_id text primary key, embedding float[2] distance_metric=cosine)");
      }
      // The embedding column is part of the model, as the PostgreSQL vector(2) column is.
      SchemaModel parsed = SchemaModel.ofSqlite(c);
      var field = SchemaModel.class.getDeclaredField("tables");
      field.setAccessible(true);
      @SuppressWarnings("unchecked")
      var tables = (java.util.Map<String, java.util.Map<String, SchemaModel.Column>>) field.get(parsed);
      assertThat(tables.get("cos_vectors")).containsKeys("chunk_id", "embedding");
      assertThat(tables.get("cos_vectors").get("embedding").type()).isEqualTo("vector(2)");
      try (Statement st = c.createStatement()) {
        st.execute("INSERT INTO cos_vectors(chunk_id, embedding) VALUES ('a', '[1,0]')");
        st.execute("INSERT INTO cos_vectors(chunk_id, embedding) VALUES ('b', '[10,5]')");
      }
      // L2 would pick b (distance 5 vs 9); cosine picks a (same direction).
      List<String> ids = new ArrayList<>();
      try (PreparedStatement ps =
          c.prepareStatement(
              "SELECT chunk_id FROM cos_vectors WHERE embedding MATCH ? AND k = 1 ORDER BY distance")) {
        ps.setString(1, "[10,0]");
        try (ResultSet rs = ps.executeQuery()) {
          while (rs.next()) {
            ids.add(rs.getString(1));
          }
        }
      }
      assertThat(ids).containsExactly("a");
    }
  }
}
