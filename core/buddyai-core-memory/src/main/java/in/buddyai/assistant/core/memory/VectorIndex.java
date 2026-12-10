package in.buddyai.assistant.core.memory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.SQLDialect;

/**
 * Vector companion of {@code memory_chunks}: sqlite-vec {@code vec0} on SQLite, pgvector HNSW on
 * PostgreSQL, both with cosine distance (ADR-006 section 5). It works on the {@link DSLContext}
 * it is given, so the caller decides the transaction (on SQLite, the writer-queue unit of work).
 * The vector tables are not in the jOOQ model (vec0 is a virtual table), so plain SQL is used.
 *
 * <p>Delete overwrites the embedding with zeros first, because vec0 may keep deleted vectors in
 * its chunk blobs and embeddings count as personal data (ADR-008 section 1).
 */
public final class VectorIndex {

  /** multilingual-e5-small (ADR-006 section 5). */
  public static final int DIMENSION = 384;

  private static final int MIN_EF_SEARCH = 40;
  private static final int MAX_EF_SEARCH = 1000; // pgvector limit

  private final DSLContext dsl;
  private final boolean postgres;

  public VectorIndex(DSLContext dsl) {
    this.dsl = Objects.requireNonNull(dsl, "dsl");
    SQLDialect family = dsl.dialect().family();
    if (family == SQLDialect.POSTGRES) {
      postgres = true;
    } else if (family == SQLDialect.SQLITE) {
      postgres = false;
    } else {
      throw new IllegalArgumentException("Unsupported dialect " + dsl.dialect());
    }
  }

  /** Inserts or replaces the vector of a chunk, atomically (a savepoint inside a caller transaction). */
  public void upsert(String chunkId, float[] embedding) {
    Objects.requireNonNull(chunkId, "chunkId");
    requireDimension(embedding);
    dsl.transaction(
        cfg -> {
          DSLContext tx = cfg.dsl();
          if (postgres) {
            tx.execute(
                "INSERT INTO memory_chunk_vectors (chunk_id, embedding) VALUES (?, cast(? as vector))"
                    + " ON CONFLICT (chunk_id) DO UPDATE SET embedding = EXCLUDED.embedding",
                chunkId,
                literal(embedding));
          } else {
            // vec0 has no ON CONFLICT: replace is delete then insert.
            tx.execute("DELETE FROM memory_chunk_vectors WHERE chunk_id = ?", chunkId);
            tx.execute(
                "INSERT INTO memory_chunk_vectors (chunk_id, embedding) VALUES (?, ?)",
                chunkId,
                blob(embedding));
          }
        });
  }

  /** Zeroes the embedding, then deletes the row, atomically. Returns the rows removed (0 or 1). */
  public int delete(String chunkId) {
    Objects.requireNonNull(chunkId, "chunkId");
    float[] zeros = new float[DIMENSION];
    return dsl.transactionResult(
        cfg -> {
          DSLContext tx = cfg.dsl();
          if (postgres) {
            tx.execute(
                "UPDATE memory_chunk_vectors SET embedding = cast(? as vector) WHERE chunk_id = ?",
                literal(zeros),
                chunkId);
          } else {
            tx.execute(
                "UPDATE memory_chunk_vectors SET embedding = ? WHERE chunk_id = ?",
                blob(zeros),
                chunkId);
          }
          return tx.execute("DELETE FROM memory_chunk_vectors WHERE chunk_id = ?", chunkId);
        });
  }

  /** Chunk ids of the {@code k} nearest vectors by cosine distance, nearest first, ties by id. */
  public List<String> knn(float[] query, int k) {
    requireDimension(query);
    if (k < 1) {
      throw new IllegalArgumentException("k must be >= 1");
    }
    if (postgres) {
      int ef = Math.min(MAX_EF_SEARCH, Math.max(MIN_EF_SEARCH, 4 * k));
      // SET LOCAL semantics (is_local = true): the setting ends with the transaction and cannot
      // leak to other users of a pooled connection.
      return dsl.transactionResult(
          cfg -> {
            DSLContext tx = cfg.dsl();
            tx.fetch("SELECT set_config('hnsw.ef_search', ?, true)", Integer.toString(ef));
            return tx.fetch(
                    "SELECT chunk_id FROM memory_chunk_vectors"
                        + " ORDER BY embedding <=> cast(? as vector), chunk_id LIMIT ?",
                    literal(query),
                    k)
                .map(r -> r.get(0, String.class).trim());
          });
    }
    // vec0 allows only ORDER BY distance; equal distances are put in id order here.
    return dsl.fetch(
            "SELECT chunk_id, distance FROM memory_chunk_vectors WHERE embedding MATCH ? AND k = ?"
                + " ORDER BY distance",
            blob(query),
            k)
        .stream()
        .sorted(
            Comparator.<Record, Double>comparing(r -> r.get(1, Double.class))
                .thenComparing(r -> r.get(0, String.class).trim()))
        .map(r -> r.get(0, String.class).trim())
        .toList();
  }

  private static void requireDimension(float[] v) {
    Objects.requireNonNull(v, "embedding");
    if (v.length != DIMENSION) {
      throw new IllegalArgumentException(
          "embedding must have " + DIMENSION + " dimensions, got " + v.length);
    }
  }

  private static byte[] blob(float[] v) {
    ByteBuffer b = ByteBuffer.allocate(v.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
    for (float f : v) {
      b.putFloat(f);
    }
    return b.array();
  }

  private static String literal(float[] v) {
    StringBuilder sb = new StringBuilder(v.length * 10).append('[');
    for (int i = 0; i < v.length; i++) {
      if (!Float.isFinite(v[i])) {
        throw new IllegalArgumentException("embedding contains a non-finite value");
      }
      if (i > 0) {
        sb.append(',');
      }
      sb.append(v[i]);
    }
    return sb.append(']').toString();
  }
}
