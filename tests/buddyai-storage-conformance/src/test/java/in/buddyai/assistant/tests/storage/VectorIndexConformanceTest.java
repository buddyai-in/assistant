package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import in.buddyai.assistant.core.memory.ChunkRepository;
import in.buddyai.assistant.core.memory.VectorIndex;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.impl.DefaultConfiguration;
import org.jooq.impl.DefaultExecuteListener;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

/** CP-P1-10: VectorIndex (vec0 / pgvector HNSW, cosine) behaves the same on both engines. */
abstract class VectorIndexConformanceTest {

  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  static String id(int i) {
    return String.format("01HZX%021d", i);
  }

  static float[] vec(Random r) {
    float[] v = new float[VectorIndex.DIMENSION];
    for (int i = 0; i < v.length; i++) {
      v[i] = (float) r.nextGaussian();
    }
    return v;
  }

  static double cosineDistance(float[] a, float[] b) {
    double dot = 0;
    double na = 0;
    double nb = 0;
    for (int i = 0; i < a.length; i++) {
      dot += a[i] * b[i];
      na += a[i] * a[i];
      nb += b[i] * b[i];
    }
    return 1 - dot / (Math.sqrt(na) * Math.sqrt(nb));
  }

  private <T> T withIndex(Function<VectorIndex, T> f) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      return f.apply(new VectorIndex(DSL.using(c, jooqDialect())));
    }
  }

  @Test
  void knnReturnsTheSameTopKAsBruteForceOnASeededSet() throws Exception {
    Random r = new Random(42);
    List<float[]> vectors = new ArrayList<>();
    for (int i = 0; i < 300; i++) {
      vectors.add(vec(r));
    }
    float[] query = vec(r);
    List<Integer> expectedIdx =
        IntStream.range(0, vectors.size())
            .boxed()
            .sorted(
                Comparator.<Integer>comparingDouble(i -> cosineDistance(vectors.get(i), query))
                    .thenComparing(VectorIndexConformanceTest::id))
            .limit(10)
            .toList();
    List<String> actual =
        withIndex(
            idx -> {
              for (int i = 0; i < vectors.size(); i++) {
                idx.upsert(id(i), vectors.get(i));
              }
              return idx.knn(query, 10);
            });
    assertThat(actual).hasSize(10);
    // Compare by distance within an epsilon: engines may order equal distances differently.
    for (int rank = 0; rank < 10; rank++) {
      int got = Integer.parseInt(actual.get(rank).substring(5));
      assertThat(cosineDistance(vectors.get(got), query))
          .isCloseTo(cosineDistance(vectors.get(expectedIdx.get(rank)), query), within(1e-5));
    }
    assertThat(actual).containsExactlyInAnyOrderElementsOf(expectedIdx.stream().map(VectorIndexConformanceTest::id).toList());
  }

  @Test
  void duplicateVectorsAreBothReturned() throws Exception {
    Random r = new Random(7);
    float[] dup = vec(r);
    withIndex(
        idx -> {
          idx.upsert(id(1), dup);
          idx.upsert(id(2), dup);
          for (int i = 3; i < 20; i++) {
            idx.upsert(id(i), vec(r));
          }
          assertThat(idx.knn(dup, 2)).containsExactlyInAnyOrder(id(1), id(2));
          return null;
        });
  }

  /** Runs {@code body} with a DSL whose statements are recorded and may be failed on a marker. */
  private <T> T withListener(DefaultExecuteListener listener, Function<DSLContext, T> body)
      throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSLContext dsl =
          DSL.using(
              new DefaultConfiguration()
                  .set(c)
                  .set(jooqDialect())
                  .set(new DefaultExecuteListenerProvider(listener)));
      return body.apply(dsl);
    }
  }

  private static DefaultExecuteListener failOn(String marker) {
    return new DefaultExecuteListener() {
      @Override
      public void executeStart(ExecuteContext ctx) {
        if (ctx.sql() != null && ctx.sql().contains(marker)) {
          throw new IllegalStateException("injected failure");
        }
      }
    };
  }

  @Test
  void zeroingUpdateRunsBeforeTheDelete() throws Exception {
    List<String> sql = new ArrayList<>();
    DefaultExecuteListener recorder =
        new DefaultExecuteListener() {
          @Override
          public void executeStart(ExecuteContext ctx) {
            sql.add(ctx.sql());
          }
        };
    withListener(
        recorder,
        dsl -> {
          VectorIndex idx = new VectorIndex(dsl);
          idx.upsert(id(1), vec(new Random(5)));
          sql.clear();
          idx.delete(id(1));
          return null;
        });
    int update = -1;
    int delete = -1;
    for (int i = 0; i < sql.size(); i++) {
      if (sql.get(i).startsWith("UPDATE memory_chunk_vectors") && update < 0) {
        update = i;
      }
      if (sql.get(i).startsWith("DELETE FROM memory_chunk_vectors") && delete < 0) {
        delete = i;
      }
    }
    assertThat(update).as("zeroing UPDATE issued").isGreaterThanOrEqualTo(0);
    assertThat(delete).as("DELETE issued").isGreaterThan(update);
  }

  @Test
  void failedUpsertKeepsTheOldVector() throws Exception {
    Random r = new Random(8);
    float[] a = vec(r);
    withIndex(
        idx -> {
          idx.upsert(id(1), a);
          idx.upsert(id(2), vec(r));
          return null;
        });
    boolean failedInsert =
        withListener(
            failOn("INSERT INTO memory_chunk_vectors"),
            dsl -> {
              try {
                new VectorIndex(dsl).upsert(id(1), vec(new Random(9)));
                return false;
              } catch (RuntimeException expected) {
                return true;
              }
            });
    assertThat(failedInsert).isTrue();
    List<String> nearest = withIndex(idx -> idx.knn(a, 1));
    assertThat(nearest).containsExactly(id(1));
  }

  @Test
  void failedChunkDeleteLeavesNothingHalfDeleted() throws Exception {
    float[] a = vec(new Random(10));
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, jooqDialect());
      new ChunkRepository(dsl).insert(ChunkConformanceTest.chunk(id(1)).build());
      new VectorIndex(dsl).upsert(id(1), a);
      new VectorIndex(dsl).upsert(id(2), vec(new Random(11)));
    }
    boolean failed =
        withListener(
            new DefaultExecuteListener() {
              @Override
              public void executeStart(ExecuteContext ctx) {
                String s = ctx.sql() == null ? "" : ctx.sql().toLowerCase();
                if (s.startsWith("delete from") && s.contains("memory_chunks") && !s.contains("vectors")) {
                  throw new IllegalStateException("injected failure");
                }
              }
            },
            dsl -> {
              try {
                new ChunkRepository(dsl).delete(id(1));
                return false;
              } catch (RuntimeException expected) {
                return true;
              }
            });
    assertThat(failed).isTrue();
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, jooqDialect());
      assertThat(new ChunkRepository(dsl).findById(id(1))).isPresent();
      assertThat(new VectorIndex(dsl).knn(a, 5)).contains(id(1));
    }
  }

  @Test
  void upsertReplacesTheVector() throws Exception {
    Random r = new Random(1);
    float[] a = vec(r);
    float[] b = vec(r);
    float[] other = vec(r);
    withIndex(
        idx -> {
          idx.upsert(id(1), a);
          idx.upsert(id(2), other);
          assertThat(idx.knn(a, 1)).containsExactly(id(1));
          idx.upsert(id(1), b); // replaces
          assertThat(idx.knn(b, 1)).containsExactly(id(1));
          assertThat(idx.knn(b, 5)).containsExactlyInAnyOrder(id(1), id(2)); // one row for id 1
          return null;
        });
  }

  @Test
  void deletedRowsAreNotReturned() throws Exception {
    Random r = new Random(2);
    float[] a = vec(r);
    withIndex(
        idx -> {
          idx.upsert(id(1), a);
          idx.upsert(id(2), vec(r));
          assertThat(idx.delete(id(1))).isEqualTo(1);
          assertThat(idx.delete(id(1))).isZero();
          assertThat(idx.knn(a, 5)).containsExactly(id(2));
          return null;
        });
  }

  @Test
  void wrongDimensionIsRejected() throws Exception {
    withIndex(
        idx -> {
          assertThatThrownBy(() -> idx.upsert(id(1), new float[383]))
              .isInstanceOf(IllegalArgumentException.class);
          assertThatThrownBy(() -> idx.upsert(id(1), new float[385]))
              .isInstanceOf(IllegalArgumentException.class);
          assertThatThrownBy(() -> idx.knn(new float[10], 3))
              .isInstanceOf(IllegalArgumentException.class);
          assertThat(idx.knn(vec(new Random(3)), 3)).isEmpty();
          return null;
        });
  }

  /** PostgreSQL has no FK cascade from the vector table: chunk delete removes the vector itself. */
  @Test
  void chunkDeleteRemovesItsVectorInTheSameUnitOfWork() throws Exception {
    Random r = new Random(4);
    float[] a = vec(r);
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSLContext dsl = DSL.using(c, jooqDialect());
      ChunkRepository repo = new ChunkRepository(dsl);
      VectorIndex idx = new VectorIndex(dsl);
      repo.insert(ChunkConformanceTest.chunk(id(1)).build());
      idx.upsert(id(1), a);
      assertThat(repo.delete(id(1))).isEqualTo(1);
      assertThat(idx.knn(a, 5)).isEmpty();
    }
  }
}
