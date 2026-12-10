package in.buddyai.assistant.core.memory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** ADR-006 section 6: NFKC, lower-case, maximal runs of categories L, M, N, Co. */
class TextIndexTokenizerTest {

  @Test
  void splitsOnPunctuationAndHyphensAndLowercases() {
    assertThat(TextIndex.tokenize("Well-Known, state-of-the-art!"))
        .containsExactly("well", "known", "state", "of", "the", "art");
  }

  @Test
  void keepsDevanagariCombiningMarksInsideTokens() {
    assertThat(TextIndex.tokenize("आशा के साथ")).containsExactly("आशा", "के", "साथ");
  }

  @Test
  void doesNotRemoveDiacriticsOrStem() {
    assertThat(TextIndex.tokenize("Café running")).containsExactly("café", "running");
  }

  @Test
  void appliesNfkcSoCompatibilityFormsMatch() {
    assertThat(TextIndex.tokenize("ﬁle ＡBC 2²")).containsExactly("file", "abc", "22");
    // decomposed e + combining acute equals precomposed
    assertThat(TextIndex.tokenize("café")).containsExactly("café");
  }

  @Test
  void emptyAndSymbolOnlyInputGivesNoTokens() {
    assertThat(TextIndex.tokenize("")).isEmpty();
    assertThat(TextIndex.tokenize(" -- !! ")).isEmpty();
  }

  @Test
  void overlongTokensAreTruncatedSoPostgresLexemeLimitCannotFail() {
    List<String> t = TextIndex.tokenize("a".repeat(5000));
    assertThat(t).hasSize(1);
    assertThat(t.get(0).codePointCount(0, t.get(0).length()))
        .isEqualTo(TextIndex.MAX_TOKEN_CODE_POINTS);
  }
}
