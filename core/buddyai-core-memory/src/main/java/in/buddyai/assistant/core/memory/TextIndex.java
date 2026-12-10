package in.buddyai.assistant.core.memory;

import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;

/**
 * Lexical companion of {@code memory_chunks}: FTS5 on SQLite, {@code tsvector} + GIN on PostgreSQL
 * (ADR-006 section 6). Tokenisation happens here, in Java, the same way for both engines, so
 * PostgreSQL's parser is bypassed: the {@code tsvector} and {@code tsquery} are built from literals.
 * Queries are OR queries; each arm orders by its score and then by chunk id.
 *
 * <p>It works on the {@link DSLContext} it is given, so the caller decides the transaction (on
 * SQLite, the writer-queue unit of work). Writes run in {@code dsl.transaction}, which is a
 * savepoint inside a caller's transaction. No session setting is changed.
 */
public final class TextIndex {

  /** Longer tokens are cut, so PostgreSQL's 2046-byte lexeme limit can never fail an index call. */
  public static final int MAX_TOKEN_CODE_POINTS = 100;

  private static final int MAX_TSVECTOR_POSITION = 16383;

  private final DSLContext dsl;
  private final boolean postgres;

  public TextIndex(DSLContext dsl) {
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

  /**
   * NFKC, then lower-case (ROOT), then maximal runs of code points in categories L, M, N and Co.
   * No stemming, no diacritic removal, no stop words. Tokens keep their order and duplicates.
   */
  public static List<String> tokenize(String text) {
    Objects.requireNonNull(text, "text");
    String s = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    List<String> tokens = new ArrayList<>();
    StringBuilder cur = new StringBuilder();
    int i = 0;
    while (i < s.length()) {
      int cp = s.codePointAt(i);
      i += Character.charCount(cp);
      if (isTokenCodePoint(cp)) {
        cur.appendCodePoint(cp);
      } else if (cur.length() > 0) {
        tokens.add(truncate(cur));
        cur.setLength(0);
      }
    }
    if (cur.length() > 0) {
      tokens.add(truncate(cur));
    }
    return List.copyOf(tokens);
  }

  private static String truncate(StringBuilder sb) {
    String t = sb.toString();
    if (t.codePointCount(0, t.length()) > MAX_TOKEN_CODE_POINTS) {
      return t.substring(0, t.offsetByCodePoints(0, MAX_TOKEN_CODE_POINTS));
    }
    return t;
  }

  private static boolean isTokenCodePoint(int cp) {
    return switch (Character.getType(cp)) {
      case Character.UPPERCASE_LETTER,
          Character.LOWERCASE_LETTER,
          Character.TITLECASE_LETTER,
          Character.MODIFIER_LETTER,
          Character.OTHER_LETTER,
          Character.NON_SPACING_MARK,
          Character.ENCLOSING_MARK,
          Character.COMBINING_SPACING_MARK,
          Character.DECIMAL_DIGIT_NUMBER,
          Character.LETTER_NUMBER,
          Character.OTHER_NUMBER,
          Character.PRIVATE_USE -> true;
      default -> false;
    };
  }

  /**
   * Indexes (or re-indexes) the text of an existing chunk, atomically. Fails with {@link
   * IllegalStateException} if the chunk row does not exist.
   */
  public void index(String chunkId, String text) {
    Objects.requireNonNull(chunkId, "chunkId");
    List<String> tokens = tokenize(text);
    dsl.transaction(
        cfg -> {
          DSLContext tx = cfg.dsl();
          if (postgres) {
            int n =
                tx.execute(
                    "UPDATE memory_chunks SET search_tsv = cast(? as tsvector) WHERE id = ?",
                    tsvectorLiteral(tokens),
                    chunkId);
            if (n == 0) {
              throw new IllegalStateException("No such chunk to index");
            }
          } else {
            if (tx.fetchOne("SELECT 1 FROM memory_chunks WHERE id = ?", chunkId) == null) {
              throw new IllegalStateException("No such chunk to index");
            }
            tx.execute("DELETE FROM memory_chunks_fts WHERE chunk_id = ?", chunkId);
            tx.execute(
                "INSERT INTO memory_chunks_fts (search_text, chunk_id) VALUES (?, ?)",
                String.join(" ", tokens),
                chunkId);
          }
        });
  }

  /**
   * Removes the chunk from the text index and returns 1 if it had an entry, else 0. On PostgreSQL
   * the entry is the {@code search_tsv} column of the chunk row, which is set to NULL.
   */
  public int delete(String chunkId) {
    Objects.requireNonNull(chunkId, "chunkId");
    return dsl.transactionResult(
        cfg -> {
          DSLContext tx = cfg.dsl();
          if (postgres) {
            return tx.execute(
                "UPDATE memory_chunks SET search_tsv = NULL WHERE id = ? AND search_tsv IS NOT NULL",
                chunkId);
          }
          return tx.execute("DELETE FROM memory_chunks_fts WHERE chunk_id = ?", chunkId);
        });
  }

  /** Ids of up to {@code limit} chunks matching any query token, best first, ties by id. */
  public List<String> query(String text, int limit) {
    return query(text, limit, VisibilityScope.OWNER, PrivacyClass.LOCAL_ONLY);
  }

  /**
   * As {@link #query(String, int)}, restricted to chunks with {@code scope >= audience} and privacy
   * class at most {@code maxPrivacy}. The filters are part of the query, so they apply before
   * ranking and before the limit.
   */
  public List<String> query(
      String text, int limit, VisibilityScope audience, PrivacyClass maxPrivacy) {
    Objects.requireNonNull(audience, "audience");
    Objects.requireNonNull(maxPrivacy, "maxPrivacy");
    if (limit < 1) {
      throw new IllegalArgumentException("limit must be >= 1");
    }
    List<String> tokens = tokenize(text).stream().distinct().toList();
    if (tokens.isEmpty()) {
      return List.of();
    }
    // Both lists come from enum constants, never from caller text.
    String scopes =
        Arrays.stream(VisibilityScope.values())
            .filter(s -> s.visibleTo(audience))
            .map(s -> "'" + s.name() + "'")
            .collect(Collectors.joining(","));
    String privacies =
        Arrays.stream(PrivacyClass.values())
            .filter(p -> p.compareTo(maxPrivacy) <= 0)
            .map(p -> "'" + p.name() + "'")
            .collect(Collectors.joining(","));
    if (postgres) {
      String q = tsqueryLiteral(tokens);
      return dsl.fetch(
              "SELECT id FROM memory_chunks WHERE search_tsv @@ cast(? as tsquery)"
                  + " AND visibility_scope IN ("
                  + scopes
                  + ") AND privacy_class IN ("
                  + privacies
                  + ") ORDER BY ts_rank(search_tsv, cast(? as tsquery)) DESC, id LIMIT ?",
              q,
              q,
              limit)
          .map(r -> r.get(0, String.class).trim());
    }
    return dsl.fetch(
            "SELECT memory_chunks_fts.chunk_id FROM memory_chunks_fts"
                + " JOIN memory_chunks m ON m.id = memory_chunks_fts.chunk_id"
                + " WHERE memory_chunks_fts MATCH ? AND m.visibility_scope IN ("
                + scopes
                + ") AND m.privacy_class IN ("
                + privacies
                + ") ORDER BY memory_chunks_fts.rank, memory_chunks_fts.chunk_id LIMIT ?",
            ftsQuery(tokens),
            limit)
        .map(r -> r.get(0, String.class).trim());
  }

  /** Tokens contain only L, M, N, Co code points, so quoting needs no escaping. */
  private static String ftsQuery(List<String> tokens) {
    return tokens.stream().map(t -> "\"" + t + "\"").collect(Collectors.joining(" OR "));
  }

  private static String tsqueryLiteral(List<String> tokens) {
    return tokens.stream().map(t -> "'" + t + "'").collect(Collectors.joining(" | "));
  }

  private static String tsvectorLiteral(List<String> tokens) {
    Map<String, List<Integer>> positions = new LinkedHashMap<>();
    for (int i = 0; i < tokens.size(); i++) {
      positions
          .computeIfAbsent(tokens.get(i), k -> new ArrayList<>())
          .add(Math.min(i + 1, MAX_TSVECTOR_POSITION));
    }
    return positions.entrySet().stream()
        .map(
            e ->
                "'"
                    + e.getKey()
                    + "':"
                    + e.getValue().stream()
                        .distinct()
                        .limit(255)
                        .map(String::valueOf)
                        .collect(Collectors.joining(",")))
        .collect(Collectors.joining(" "));
  }
}
