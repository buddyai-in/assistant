package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    List<String> expected =
        IntStream.range(0, vectors.size())
            .boxed()
            .sorted(Comparator.comparingDouble(i -> cosineDistance(vectors.get(i), query)))
            .limit(10)
            .map(VectorIndexConformanceTest::id)
            .toList();
    List<String> actual =
        withIndex(
            idx -> {
              for (int i = 0; i < vectors.size(); i++) {
                idx.upsert(id(i), vectors.get(i));
              }
              return idx.knn(query, 10);
            });
    assertThat(actual).containsExactlyElementsOf(expected);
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
