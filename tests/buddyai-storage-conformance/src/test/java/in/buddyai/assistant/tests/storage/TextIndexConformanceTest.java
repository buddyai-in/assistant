package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.core.memory.ChunkRepository;
import in.buddyai.assistant.core.memory.TextIndex;
import in.buddyai.assistant.core.memory.VisibilityScope;
import in.buddyai.assistant.core.storage.StorageRuntime;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.impl.DefaultConfiguration;
import org.jooq.impl.DefaultExecuteListener;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.Test;

/** CP-P1-09: TextIndex (FTS5 / tsvector, Java tokeniser) behaves the same on both engines. */
abstract class TextIndexConformanceTest {

  abstract StorageRuntime runtime();

  abstract SQLDialect jooqDialect();

  static String id(int i) {
    return String.format("01HZX%021d", i);
  }

  private <T> T withDsl(Function<DSLContext, T> f) throws SQLException {
    try (Connection c = runtime().writeDataSource().getConnection()) {
      return f.apply(DSL.using(c, jooqDialect()));
    }
  }

  /** Inserts a chunk row and indexes its text. */
  private static void add(DSLContext dsl, String id, String text) {
    add(dsl, id, text, VisibilityScope.OWNER, PrivacyClass.CLOUD_OK);
  }

  private static void add(
      DSLContext dsl, String id, String text, VisibilityScope scope, PrivacyClass privacy) {
    new ChunkRepository(dsl)
        .insert(
            ChunkConformanceTest.chunk(id)
                .searchText(text)
                .visibilityScope(scope)
                .privacyClass(privacy)
                .build());
    new TextIndex(dsl).index(id, text);
  }

  private static final String[] FIXTURE = {
    "Meeting with Asha on Friday", // 0
    "आशा के साथ शुक्रवार को बैठक", // 1
    "Café near the old-town square", // 2
    "state-of-the-art well-known tools", // 3
    "Rice and dal for dinner", // 4
    "Invoice number 20481 is due", // 5
    "Dentist appointment moved to Tuesday", // 6
    "Résumé of Zoë Müller", // 7
    "दाल चावल रात के खाने के लिए", // 8
    "Buy milk, eggs and bread", // 9
    "Wi-Fi password rotated", // 10
    "सोमवार की बैठक रद्द", // 11
    "The old town has a cafe too", // 12
    "Naïve approach to the problem", // 13
    "Friday dinner with Asha and Ravi", // 14
    "Ravi's birthday gift ideas", // 15
    "Tax return deadline 2026", // 16
    "प्रिय आशा, शुक्रवार मिलते हैं", // 17
    "Flight to Pune on Tuesday", // 18
    "Doctor's note for Zoë", // 19
  };

  private static List<String> fixture50() {
    List<String> docs = new ArrayList<>(List.of(FIXTURE));
    for (int i = docs.size(); i < 50; i++) {
      docs.add("filler note " + i + " about misc topic" + (i % 7));
    }
    return docs;
  }

  @Test
  void resultSetsMatchTheTokenOracleOnA50DocFixture() throws Exception {
    List<String> docs = fixture50();
    String[] queries = {
      "Asha", "आशा", "शुक्रवार बैठक", "old-town", "well known", "cafe", "café", "Zoë", "zoe",
      "Tuesday dinner", "20481", "wi fi", "state of the art", "nothing-matches-this", "बैठक OR dal"
    };
    withDsl(
        dsl -> {
          for (int i = 0; i < docs.size(); i++) {
            add(dsl, id(i), docs.get(i));
          }
          TextIndex idx = new TextIndex(dsl);
          for (String q : queries) {
            Set<String> qt = new HashSet<>(TextIndex.tokenize(q));
            Set<String> expected = new HashSet<>();
            for (int i = 0; i < docs.size(); i++) {
              if (TextIndex.tokenize(docs.get(i)).stream().anyMatch(qt::contains)) {
                expected.add(id(i));
              }
            }
            assertThat(idx.query(q, 100))
                .as("query %s", q)
                .containsExactlyInAnyOrderElementsOf(expected);
          }
          // accents are not folded (ADR-006): "cafe" does not match "café"
          assertThat(idx.query("cafe", 100)).containsExactlyInAnyOrder(id(12));
          assertThat(idx.query("café", 100)).containsExactlyInAnyOrder(id(2));
          // Devanagari matras stay inside tokens
          assertThat(idx.query("आशा", 100)).containsExactlyInAnyOrder(id(1), id(17));
          return null;
        });
  }

  @Test
  void emptyOrSymbolOnlyQueryReturnsNothing() throws Exception {
    withDsl(
        dsl -> {
          add(dsl, id(1), "hello world");
          assertThat(new TextIndex(dsl).query("", 10)).isEmpty();
          assertThat(new TextIndex(dsl).query(" -- \"'* ", 10)).isEmpty();
          return null;
        });
  }

  @Test
  void queryMetacharactersAreHarmless() throws Exception {
    withDsl(
        dsl -> {
          add(dsl, id(1), "hello world near and or not");
          TextIndex idx = new TextIndex(dsl);
          assertThat(idx.query("hello\" OR \"x", 10)).containsExactly(id(1));
          assertThat(idx.query("NOT AND OR NEAR(", 10)).containsExactly(id(1));
          assertThat(idx.query("'; DROP TABLE memory_chunks; --", 10)).isEmpty();
          return null;
        });
  }

  @Test
  void deletedChunkIsNotReturnedAndChunkRepositoryDeleteRemovesTheTextEntry() throws Exception {
    withDsl(
        dsl -> {
          add(dsl, id(1), "alpha beta");
          add(dsl, id(2), "alpha gamma");
          TextIndex idx = new TextIndex(dsl);
          assertThat(idx.delete(id(1))).isEqualTo(1);
          assertThat(idx.delete(id(1))).isZero();
          assertThat(idx.query("alpha", 10)).containsExactly(id(2));
          assertThat(new ChunkRepository(dsl).delete(id(2))).isEqualTo(1);
          assertThat(idx.query("alpha", 10)).isEmpty();
          // no orphaned text entry is left behind (SQLite FTS5 rows would survive the chunk row)
          assertThat(idx.delete(id(2))).isZero();
          return null;
        });
  }

  @Test
  void reindexReplacesTheTokens() throws Exception {
    withDsl(
        dsl -> {
          add(dsl, id(1), "alpha");
          TextIndex idx = new TextIndex(dsl);
          idx.index(id(1), "beta");
          assertThat(idx.query("alpha", 10)).isEmpty();
          assertThat(idx.query("beta", 10)).containsExactly(id(1));
          return null;
        });
  }

  @Test
  void indexingAnUnknownChunkIsRejected() throws Exception {
    withDsl(
        dsl -> {
          assertThatThrownBy(() -> new TextIndex(dsl).index(id(9), "alpha"))
              .isInstanceOf(IllegalStateException.class);
          assertThat(new TextIndex(dsl).query("alpha", 10)).isEmpty();
          return null;
        });
  }

  @Test
  void equalScoresAreOrderedById() throws Exception {
    withDsl(
        dsl -> {
          for (int i = 5; i >= 1; i--) { // inserted in reverse id order
            add(dsl, id(i), "same words here");
          }
          assertThat(new TextIndex(dsl).query("same", 3)).containsExactly(id(1), id(2), id(3));
          return null;
        });
  }

  /** Equal length, nested matches (4, 3, 2, 1 distinct query tokens): the order is unambiguous. */
  @Test
  void identicalOrderOnTheUnambiguousFixture() throws Exception {
    withDsl(
        dsl -> {
          add(dsl, id(1), "q1 f01 f02 f03 f04 f05");
          add(dsl, id(2), "q1 q2 f06 f07 f08 f09");
          add(dsl, id(3), "q1 q2 q3 f10 f11 f12");
          add(dsl, id(4), "q1 q2 q3 q4 f13 f14");
          add(dsl, id(5), "f15 f16 f17 f18 f19 f20");
          assertThat(new TextIndex(dsl).query("q1 q2 q3 q4", 10))
              .containsExactly(id(4), id(3), id(2), id(1));
          return null;
        });
  }

  @Test
  void scopeAndPrivacyFiltersRunBeforeRankingAndLimit() throws Exception {
    withDsl(
        dsl -> {
          // the best matches are out of scope; limit 2 must still return two in-scope chunks
          add(dsl, id(1), "gold silver bronze", VisibilityScope.OWNER, PrivacyClass.CLOUD_OK);
          add(dsl, id(2), "gold silver bronze", VisibilityScope.EXTERNAL, PrivacyClass.LOCAL_ONLY);
          add(dsl, id(3), "gold x1 x2", VisibilityScope.EXTERNAL, PrivacyClass.CLOUD_OK);
          add(dsl, id(4), "silver y1 y2", VisibilityScope.HOUSEHOLD, PrivacyClass.CLOUD_OK);
          add(dsl, id(5), "bronze z1 z2", VisibilityScope.EXTERNAL, PrivacyClass.CLOUD_OK);
          TextIndex idx = new TextIndex(dsl);
          assertThat(
                  idx.query("gold silver bronze", 2, VisibilityScope.EXTERNAL, PrivacyClass.CLOUD_OK))
              .containsExactlyInAnyOrder(id(3), id(5));
          assertThat(
                  idx.query(
                      "gold silver bronze", 10, VisibilityScope.HOUSEHOLD, PrivacyClass.CLOUD_OK))
              .containsExactlyInAnyOrder(id(3), id(4), id(5));
          assertThat(
                  idx.query(
                      "gold silver bronze", 10, VisibilityScope.OWNER, PrivacyClass.LOCAL_ONLY))
              .containsExactlyInAnyOrder(id(1), id(2), id(3), id(4), id(5));
          return null;
        });
  }

  @Test
  void failedIndexKeepsTheOldEntry() throws Exception {
    withDsl(
        dsl -> {
          add(dsl, id(1), "alpha");
          return null;
        });
    boolean failed;
    try (Connection c = runtime().writeDataSource().getConnection()) {
      DSLContext dsl =
          DSL.using(
              new DefaultConfiguration()
                  .set(c)
                  .set(jooqDialect())
                  .set(
                      new DefaultExecuteListenerProvider(
                          new DefaultExecuteListener() {
                            @Override
                            public void executeStart(ExecuteContext ctx) {
                              String s = ctx.sql() == null ? "" : ctx.sql().toLowerCase();
                              if (s.startsWith("insert into memory_chunks_fts")
                                  || s.contains("set search_tsv")) {
                                throw new IllegalStateException("injected failure");
                              }
                            }
                          })));
      try {
        new TextIndex(dsl).index(id(1), "beta");
        failed = false;
      } catch (RuntimeException expected) {
        failed = true;
      }
    }
    assertThat(failed).isTrue();
    // SQLite deletes the old row before the failing insert; atomicity shows as the old entry
    // still being there. PostgreSQL fails its single UPDATE.
    List<String> remaining = withDsl(dsl -> new TextIndex(dsl).query("alpha", 10));
    assertThat(remaining).containsExactly(id(1));
  }
}
