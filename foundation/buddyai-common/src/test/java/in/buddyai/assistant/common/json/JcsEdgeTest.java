package in.buddyai.assistant.common.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/**
 * Extra RFC 8785 edge cases added in review (CP-P0-03). Expected values are ES6
 * Number.prototype.toString / JSON.stringify output, not values produced by this implementation.
 */
class JcsEdgeTest {

  @ParameterizedTest(name = "{0} -> {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "-0             | 0",
        "-0.0           | 0",
        "-0e5           | 0",
        "4.9e-324       | 5e-324",
        "-5e-324        | -5e-324",
        "1e-323         | 1e-323",
        "1.5e-323       | 1.5e-323",
        "1.7976931348623157e308 | 1.7976931348623157e+308",
        "9.999999999999999e20 | 999999999999999900000",
        "1e21           | 1e+21",
        "1e23           | 1e+23",
        "1e16           | 10000000000000000",
        "0.000001       | 0.000001",
        "0.0000001      | 1e-7",
        "0.30000000000000004 | 0.30000000000000004",
        "-1.5e-7        | -1.5e-7",
        "123e-2         | 1.23",
        "9007199254740991  | 9007199254740991",
        "-9007199254740991 | -9007199254740991",
      })
  void es6_number_formatting(String input, String expected) {
    assertThat(Jcs.canonicalize(input)).isEqualTo(expected);
  }

  @Test
  void keys_sort_by_utf16_code_units_not_code_points() {
    // U+1F600 is D83D DE00 in UTF-16, so it sorts before U+E000 (code point order would be reversed).
    assertThat(Jcs.canonicalize("{\"\\ue000\":1,\"\\ud83d\\ude00\":2}"))
        .isEqualTo("{\"\ud83d\ude00\":2,\"\ue000\":1}");
  }

  @Test
  void escaped_surrogate_pair_is_emitted_raw() {
    assertThat(Jcs.canonicalize("\"\\ud83d\\ude00\"")).isEqualTo("\"\ud83d\ude00\"");
  }

  @Test
  void string_escaping_only_quote_backslash_and_controls() {
    assertThat(Jcs.canonicalize("\"\\u001f\\u0000\\u007f\\u2028\\u0080/\""))
        .isEqualTo("\"\\u001f\\u0000\u007f\u2028\u0080/\"");
  }

  @Test
  void rejects_lone_and_reversed_surrogates() {
    assertThatThrownBy(() -> Jcs.canonicalize("\"\\udc00\"")).isInstanceOf(JcsException.class);
    assertThatThrownBy(() -> Jcs.canonicalize("\"\\ude00\\ud83d\"")).isInstanceOf(JcsException.class);
    assertThatThrownBy(() -> Jcs.canonicalize("{\"\\ud800\":1}")).isInstanceOf(JcsException.class);
  }

  @Test
  void rejects_invalid_number_syntax() {
    for (String bad : new String[] {"01", "1.", ".5", "+1", "1e", "-", "1e400"}) {
      assertThatThrownBy(() -> Jcs.canonicalize(bad)).as(bad).isInstanceOf(JcsException.class);
    }
  }
}
