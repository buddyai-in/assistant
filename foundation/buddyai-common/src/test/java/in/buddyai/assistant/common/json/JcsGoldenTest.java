package in.buddyai.assistant.common.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.hash.Sha256Digest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/** Golden vectors V1-V3 and negative vectors copied from docs/specs/contracts-spec.md section 10. */
class JcsGoldenTest {

  static String resource(String name) {
    try (InputStream in = JcsGoldenTest.class.getResourceAsStream("/golden/" + name)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  void v1_rfc8785_numbers_escapes_literals() {
    // TODO(contracts-spec section 10, V1): the spec's printed input has a corrupted string tail
    // (unescaped quote; not valid JSON). v1-input.json uses the RFC 8785 section 3.2.2 tail
    // (B as u0042, quote as u0022, backslash as u005C, then escaped backslash, quote, slash).
    // Expected canonical string, hex and hash below are the spec's, unchanged.
    String canonical = Jcs.canonicalize(resource("v1-input.json"));
    assertThat(canonical)
        .isEqualTo(
            "{\"literals\":[null,true,false],\"numbers\":[333333333.3333333,1e+30,4.5,0.002,1e-27],"
                + "\"string\":\"\u20ac$\\u000f\\nA'B\\\"\\\\\\\\\\\"/\"}");
    assertThat(canonical).isEqualTo(resource("v1-canonical.json"));
    byte[] utf8 = Jcs.canonicalUtf8(resource("v1-input.json"));
    assertThat(utf8).hasSize(118);
    assertThat(HexFormat.of().formatHex(utf8))
        .isEqualTo(
            "7b226c69746572616c73223a5b6e756c6c2c747275652c66616c73655d2c226e756d62657273223a5b3333333333333333332e333333333333332c31652b33302c342e352c302e3030322c31652d32375d2c22737472696e67223a22e282ac245c75303030665c6e4127425c225c5c5c5c5c222f227d");
    assertThat(Sha256.of(utf8))
        .isEqualTo(
            Sha256Digest.parse(
                "sha256:2d5e01a318d0f0879ab568c4be289c8b1f64ef8921a53c6277d5e069978baacb"));
  }

  @Test
  void v2_rfc8785_key_sorting_utf16_order() {
    byte[] utf8 = Jcs.canonicalUtf8(resource("v2-input.json"));
    assertThat(utf8).hasSize(180);
    assertThat(HexFormat.of().formatHex(utf8))
        .isEqualTo(
            "7b225c72223a2243617272696167652052657475726e222c2231223a224f6e65222c22c280223a22436f6e74726f6c222c22c3b6223a224c6174696e20536d616c6c204c6574746572204f205769746820446961657265736973222c22e282ac223a224575726f205369676e222c22f09f9880223a22456d6f6a693a204772696e6e696e672046616365222c22efacb3223a22486562726577204c65747465722044616c6574205769746820446167657368227d");
    assertThat(Sha256.of(utf8))
        .isEqualTo(
            Sha256Digest.parse(
                "sha256:5e321556d22018a9656991a9e94f77ec175fa193e52a2429d312f8419ec8b08c"));
  }

  @Test
  void v3_empty_containers_and_number_boundaries() {
    String canonical = Jcs.canonicalize(resource("v3-input.json"));
    assertThat(canonical)
        .isEqualTo(
            "{\"a\":{},\"b\":[],\"c\":{\"s\":9007199254740991,\"t\":-1.5,\"u\":0.000001,\"v\":1e-7,"
                + "\"w\":100000000000000000000,\"x\":1e+21,\"y\":0,\"z\":0}}");
    assertThat(canonical).isEqualTo(resource("v3-canonical.json"));
    assertThat(Jcs.canonicalUtf8(resource("v3-input.json"))).hasSize(121);
    assertThat(Sha256.of(Jcs.canonicalUtf8(resource("v3-input.json"))))
        .isEqualTo(
            Sha256Digest.parse(
                "sha256:5a5d978dc1ed6c868518422943a12043a7f472cbceb0b1ba8f09cd0a7346b142"));
  }

  @Test
  void negative_duplicate_key() {
    assertThatThrownBy(() -> Jcs.canonicalize("{\"a\":1,\"a\":2}")).isInstanceOf(JcsException.class);
  }

  @Test
  void negative_lone_surrogate() {
    assertThatThrownBy(() -> Jcs.canonicalize("{\"a\":\"\\ud800\"}")).isInstanceOf(JcsException.class);
  }

  @Test
  void negative_integer_beyond_2_pow_53() {
    assertThatThrownBy(() -> Jcs.canonicalize("{\"a\":9007199254740992}"))
        .isInstanceOf(JcsException.class);
    assertThatThrownBy(() -> Jcs.canonicalize("{\"a\":-9007199254740992}"))
        .isInstanceOf(JcsException.class);
  }

  @Test
  void negative_trailing_garbage() {
    assertThatThrownBy(() -> Jcs.canonicalize("{\"a\":1}x")).isInstanceOf(JcsException.class);
  }

  @Test
  void jcsException_is_illegal_argument() {
    assertThat(new JcsException("x")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void edge_numbers_and_nesting() {
    assertThat(Jcs.canonicalize("[-0, 0.0, 1E2, 1.2345678901234568e20, 1.5e300, 5e-324, 0.1, 100]"))
        .isEqualTo("[0,0,100,123456789012345680000,1.5e+300,5e-324,0.1,100]");
    assertThat(
            Jcs.canonicalize(
                "  { \"b\" : [ 1 , { \"d\":2,\"c\":3 } ] , \"a\":\"\\u00e9\\/\\u007f\\t\" } "))
        .isEqualTo("{\"a\":\"\u00e9/\u007f\\t\",\"b\":[1,{\"c\":3,\"d\":2}]}");
  }

  @Test
  void scalars_at_top_level_are_allowed() {
    assertThat(Jcs.canonicalize("\"x\"")).isEqualTo("\"x\"");
    assertThat(Jcs.canonicalize("null")).isEqualTo("null");
  }

  @Test
  void invalid_json_is_jcs_exception() {
    assertThatThrownBy(() -> Jcs.canonicalize("{")).isInstanceOf(JcsException.class);
    assertThatThrownBy(() -> Jcs.canonicalize("")).isInstanceOf(JcsException.class);
    assertThatThrownBy(() -> Jcs.canonicalize("{\"a\":NaN}")).isInstanceOf(JcsException.class);
  }

  @Test
  void canonicalize_node_matches_string_form() {
    var node = BuddyJson.mapper().readTree("{\"b\":2,\"a\":[true,null]}");
    assertThat(Jcs.canonicalize(node)).isEqualTo("{\"a\":[true,null],\"b\":2}");
  }

  @Test
  void idempotent() {
    String once = Jcs.canonicalize(resource("v2-input.json"));
    assertThat(Jcs.canonicalize(once)).isEqualTo(once);
  }
}
