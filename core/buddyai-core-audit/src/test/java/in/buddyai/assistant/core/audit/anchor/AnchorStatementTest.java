package in.buddyai.assistant.core.audit.anchor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.core.audit.spec.AuditGoldenFileTest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** CP-P1-32: the anchor statement matches the golden vector and round-trips. */
class AnchorStatementTest {

  private static JsonNode vector() {
    return AuditGoldenFileTest.golden().get("anchorStatementVectors").get(0);
  }

  private static String canonical() {
    return vector().get("canonical").asString();
  }

  private static AnchorStatement fromVector() {
    JsonNode in = vector().get("input");
    return new AnchorStatement(
        Ulid.parse(in.get("installId").asString()),
        in.get("seq").asLong(),
        Sha256Digest.parse(in.get("hash").asString()),
        in.get("recordedAt").asLong(),
        Ulid.parse(in.get("signerKeyId").asString()));
  }

  private static byte[] utf8(String s) {
    return s.getBytes(StandardCharsets.UTF_8);
  }

  @Test
  void canonicalFormMatchesTheGoldenVector() {
    assertThat(new String(fromVector().bytes(), StandardCharsets.UTF_8)).isEqualTo(canonical());
  }

  @Test
  void parseRoundTrips() {
    AnchorStatement s = fromVector();
    assertThat(AnchorStatement.parse(s.bytes())).isEqualTo(s);
  }

  @Test
  void parseRejectsNonCanonicalBytesAndDuplicateKeys() {
    String ok = canonical();
    assertThatThrownBy(() -> AnchorStatement.parse(utf8(ok.replace("{", "{ "))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AnchorStatement.parse(utf8(ok.replace("\"seq\":3,", "\"seq\":3,\"seq\":4,"))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parseRejectsBadInput() {
    String ok = canonical();
    assertThatThrownBy(() -> AnchorStatement.parse(utf8("not json")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AnchorStatement.parse(utf8(ok.replace("\"v\":1", "\"v\":2"))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AnchorStatement.parse(utf8(ok.replace("\"seq\":3,", ""))))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AnchorStatement.parse(utf8(ok.replace("}", ",\"x\":1}"))))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
