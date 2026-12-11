package in.buddyai.assistant.core.memory;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.core.memory.db.Tables;
import java.util.Arrays;
import java.util.List;
import org.jooq.Field;
import org.junit.jupiter.api.Test;

/**
 * jOOQ classes are generated from this module's SQLite migrations (no Docker). The FTS5 and vec0
 * virtual tables sit inside {@code [jooq ignore]} markers, so only real tables are generated.
 */
class GeneratedJooqTest {

  @Test
  void generatedTableMatchesTheSqliteMigration() {
    assertThat(Tables.MEMORY_CHUNKS.getName()).isEqualToIgnoringCase("memory_chunks");
    List<String> columns =
        Arrays.stream(Tables.MEMORY_CHUNKS.fields()).map(Field::getName).toList();
    assertThat(columns)
        .containsExactly(
            "id",
            "subject_id",
            "source",
            "origin_event_id",
            "content",
            "search_text",
            "trust_level",
            "privacy_class",
            "visibility_scope",
            "model_id",
            "observed_at",
            "created_at");
    // BIGINT instants map to 64-bit Long, not Integer.
    assertThat(Tables.MEMORY_CHUNKS.OBSERVED_AT.getType()).isEqualTo(Long.class);
    assertThat(Tables.MEMORY_CHUNKS.CREATED_AT.getType()).isEqualTo(Long.class);
  }

  @Test
  void factVersionsCarryTheNullableProposalLink() {
    assertThat(Tables.FACT_VERSIONS.PROPOSAL_ID.getDataType().nullable()).isTrue();
    assertThat(Tables.FACT_VERSIONS.getReferences())
        .anyMatch(r -> r.getKey().getTable().equals(Tables.FACT_PROPOSALS));
  }

  @Test
  void virtualTablesAreNotGenerated() {
    assertThat(Tables.class.getDeclaredFields())
        .extracting(java.lang.reflect.Field::getName)
        .containsExactlyInAnyOrder(
            "MEMORY_CHUNKS",
            "ENTITIES",
            "RELATIONS",
            "FACTS",
            "FACT_VERSIONS",
            "FACT_PROPOSALS",
            "APPROVALS",
            "WORKING_STATE");
  }
}
