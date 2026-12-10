package in.buddyai.assistant.core.memory;

import static in.buddyai.assistant.core.memory.db.Tables.MEMORY_CHUNKS;

import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Record;

/**
 * jOOQ access to {@code memory_chunks}. It works on the {@link DSLContext} it is given, so the
 * caller decides the transaction (on SQLite, the writer-queue unit of work). Text and vector
 * companions are maintained by the text and vector indexes, not here.
 */
public final class ChunkRepository {

  private final DSLContext dsl;

  public ChunkRepository(DSLContext dsl) {
    this.dsl = Objects.requireNonNull(dsl, "dsl");
  }

  /** Inserts the chunk; a duplicate id fails with a {@code DataAccessException}. */
  public void insert(Chunk chunk) {
    Objects.requireNonNull(chunk, "chunk");
    dsl.insertInto(MEMORY_CHUNKS)
        .set(MEMORY_CHUNKS.ID, chunk.id())
        .set(MEMORY_CHUNKS.SUBJECT_ID, chunk.subjectId())
        .set(MEMORY_CHUNKS.SOURCE, chunk.source())
        .set(MEMORY_CHUNKS.ORIGIN_EVENT_ID, chunk.originEventId())
        .set(MEMORY_CHUNKS.CONTENT, chunk.content())
        .set(MEMORY_CHUNKS.SEARCH_TEXT, chunk.searchText())
        .set(MEMORY_CHUNKS.TRUST_LEVEL, chunk.trustLevel().name())
        .set(MEMORY_CHUNKS.PRIVACY_CLASS, chunk.privacyClass().name())
        .set(MEMORY_CHUNKS.VISIBILITY_SCOPE, chunk.visibilityScope().name())
        .set(MEMORY_CHUNKS.MODEL_ID, chunk.modelId())
        .set(MEMORY_CHUNKS.OBSERVED_AT, chunk.observedAt().toEpochMilli())
        .set(MEMORY_CHUNKS.CREATED_AT, chunk.createdAt().toEpochMilli())
        .execute();
  }

  public Optional<Chunk> findById(String id) {
    Objects.requireNonNull(id, "id");
    return dsl.selectFrom(MEMORY_CHUNKS)
        .where(MEMORY_CHUNKS.ID.eq(id))
        .fetchOptional()
        .map(ChunkRepository::toChunk);
  }

  /**
   * Deletes the row, its vector and its text-index entry in the same unit of work (PostgreSQL has
   * no FK cascade to the vector table, and the FTS5 table is virtual) and returns the number of chunk rows removed (0 or 1).
   */
  public int delete(String id) {
    Objects.requireNonNull(id, "id");
    return dsl.transactionResult(
        cfg -> {
          DSLContext tx = cfg.dsl();
          new VectorIndex(tx).delete(id);
          new TextIndex(tx).delete(id);
          return tx.deleteFrom(MEMORY_CHUNKS).where(MEMORY_CHUNKS.ID.eq(id)).execute();
        });
  }

  private static Chunk toChunk(Record r) {
    return new Chunk(
        r.get(MEMORY_CHUNKS.ID).trim(),
        r.get(MEMORY_CHUNKS.SUBJECT_ID),
        r.get(MEMORY_CHUNKS.SOURCE),
        trimOrNull(r.get(MEMORY_CHUNKS.ORIGIN_EVENT_ID)),
        r.get(MEMORY_CHUNKS.CONTENT),
        r.get(MEMORY_CHUNKS.SEARCH_TEXT),
        TrustLevel.valueOf(r.get(MEMORY_CHUNKS.TRUST_LEVEL)),
        PrivacyClass.valueOf(r.get(MEMORY_CHUNKS.PRIVACY_CLASS)),
        VisibilityScope.valueOf(r.get(MEMORY_CHUNKS.VISIBILITY_SCOPE)),
        r.get(MEMORY_CHUNKS.MODEL_ID),
        Instant.ofEpochMilli(r.get(MEMORY_CHUNKS.OBSERVED_AT)),
        Instant.ofEpochMilli(r.get(MEMORY_CHUNKS.CREATED_AT)));
  }

  private static String trimOrNull(String s) {
    return s == null ? null : s.trim();
  }
}
