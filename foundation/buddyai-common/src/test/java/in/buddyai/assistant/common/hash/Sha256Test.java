package in.buddyai.assistant.common.hash;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class Sha256Test {

  @Test
  void sanityVectors() {
    assertThat(Sha256.of(new byte[0]).toString())
        .isEqualTo("sha256:e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
    assertThat(Sha256.of("abc".getBytes(StandardCharsets.UTF_8)).toString())
        .isEqualTo("sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
  }

  @Test
  void parseRoundTripAndEquality() {
    String t = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    Sha256Digest d = Sha256Digest.parse(t);
    assertThat(d.toString()).isEqualTo(t);
    assertThat(d).isEqualTo(Sha256Digest.parse(t)).hasSameHashCodeAs(Sha256Digest.parse(t));
    assertThat(d.constantTimeEquals(Sha256Digest.parse(t))).isTrue();
    assertThat(d.constantTimeEquals(Sha256.of(new byte[0]))).isFalse();
  }

  @Test
  void bytesReturnsCopyAndInputIsCopied() {
    byte[] raw = new byte[32];
    Sha256Digest d = new Sha256Digest(raw);
    raw[0] = 1;
    assertThat(d.bytes()[0]).isZero();
    d.bytes()[1] = 1;
    assertThat(d.bytes()[1]).isZero();
  }

  @Test
  void rejectsMalformed() {
    assertThatThrownBy(() -> new Sha256Digest(new byte[31]))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Sha256Digest.parse("sha256:ABC"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                Sha256Digest.parse(
                    "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                Sha256Digest.parse(
                    "sha256:E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void jacksonStringForm() {
    var m = BuddyJson.mapper();
    Sha256Digest d = Sha256.of(new byte[0]);
    String json = m.writeValueAsString(d);
    assertThat(json).isEqualTo("\"" + d + "\"");
    assertThat(m.readValue(json, Sha256Digest.class)).isEqualTo(d);
  }

  @Test
  void ofCanonicalHashesUtf8Bytes() {
    CanonicalJson c = CanonicalJson.of("{\"b\":1,\"a\":2}");
    assertThat(Sha256.ofCanonical(c))
        .isEqualTo(Sha256.of("{\"a\":2,\"b\":1}".getBytes(StandardCharsets.UTF_8)));
  }
}
