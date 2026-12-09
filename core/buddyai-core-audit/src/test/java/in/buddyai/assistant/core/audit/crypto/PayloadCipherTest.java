package in.buddyai.assistant.core.audit.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.core.audit.spec.AuditGoldenFileTest;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import javax.crypto.AEADBadTagException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** CP-P1-28. */
class PayloadCipherTest {

  static final Ulid EVENT = Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0A1B");
  static final Ulid KEY = Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0C2D");
  static final PayloadAad AAD = new PayloadAad(EVENT, "memory.fact.proposed", KEY, 1);

  final PayloadCipher cipher = new PayloadCipher(new SecureRandom());

  static byte[] dek() {
    byte[] d = new byte[32];
    for (int i = 0; i < 32; i++) {
      d[i] = (byte) i;
    }
    return d;
  }

  static CanonicalJson json(String s) {
    return CanonicalJson.of(s);
  }

  @Test
  void roundTrip() throws Exception {
    CanonicalJson p = json("{\"state\":\"PROPOSED\",\"factId\":\"x\"}");
    byte[] stored = cipher.encrypt(dek(), AAD, p, Set.of());
    assertThat(cipher.decrypt(dek(), AAD, stored)).isEqualTo(p);
    assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("PROPOSED");
  }

  @Test
  void swappedAadFailsWithBadTag() {
    byte[] stored = cipher.encrypt(dek(), AAD, json("{\"a\":1}"), Set.of());
    for (PayloadAad other :
        new PayloadAad[] {
          new PayloadAad(EVENT, "memory.fact.proposed", KEY, 2),
          new PayloadAad(EVENT, "memory.fact.written", KEY, 1),
          new PayloadAad(Ulid.parse("01J9ZK3Q8N5W2R7T4V6X8Y0A1C"), "memory.fact.proposed", KEY, 1),
          new PayloadAad(EVENT, "memory.fact.proposed", Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0E3F"), 1)
        }) {
      assertThatThrownBy(() -> cipher.decrypt(dek(), other, stored))
          .isInstanceOf(AEADBadTagException.class);
    }
  }

  @Test
  void tamperedCiphertextNonceOrTagFailsWithBadTag() {
    byte[] stored = cipher.encrypt(dek(), AAD, json("{\"a\":1}"), Set.of());
    for (int i : new int[] {0, 12, stored.length - 1}) {
      byte[] bad = stored.clone();
      bad[i] ^= 1;
      assertThatThrownBy(() -> cipher.decrypt(dek(), AAD, bad)).isInstanceOf(AEADBadTagException.class);
    }
  }

  @Test
  void wrongDekFailsAndTruncatedInputIsRejected() {
    byte[] stored = cipher.encrypt(dek(), AAD, json("{\"a\":1}"), Set.of());
    byte[] other = dek();
    other[0] ^= 1;
    assertThatThrownBy(() -> cipher.decrypt(other, AAD, stored)).isInstanceOf(AEADBadTagException.class);
    assertThatThrownBy(() -> cipher.decrypt(dek(), AAD, new byte[27]))
        .isInstanceOf(AEADBadTagException.class);
  }

  @Test
  void tenThousandEncryptionsNeverReuseANonce() throws Exception {
    Set<String> nonces = new HashSet<>();
    CanonicalJson p = json("{\"a\":1}");
    for (int i = 0; i < 10_000; i++) {
      byte[] stored = cipher.encrypt(dek(), AAD, p, Set.of());
      assertThat(nonces.add(HexFormat.of().formatHex(Arrays.copyOfRange(stored, 0, 12)))).isTrue();
    }
  }

  @Test
  void neverLogCanaryIsAbsentFromDecryptedPlaintext() throws Exception {
    CanonicalJson p =
        json("{\"otp\":\"CANARY-482913\",\"nested\":{\"pin\":\"CANARY-7788\"},\"list\":[\"CANARY-L0\",\"ok\"],\"keep\":\"visible\"}");
    byte[] stored =
        cipher.encrypt(dek(), AAD, p, Set.of("/otp", "/nested/pin", "/list/0"));
    String plain = cipher.decrypt(dek(), AAD, stored).value();
    assertThat(plain).doesNotContain("CANARY").contains("visible").contains("NEVER_LOG");
    JsonNode t = cipher.decrypt(dek(), AAD, stored).toTree();
    assertThat(t.get("otp").get("redacted").asString()).isEqualTo("NEVER_LOG");
    assertThat(t.get("otp").get("hmac").asString()).startsWith("hmac-sha256:");
    assertThat(t.get("list").get(1).asString()).isEqualTo("ok");
  }

  @Test
  void pointerMatchingNothingIsRejected() {
    CanonicalJson p = json("{\"otp\":\"1\",\"list\":[\"a\"],\"nested\":{\"pin\":\"2\"}}");
    for (String bad : new String[] {"/typo", "/nested/nope", "/list/5", "/otp/deeper", "/list/x", "/list/01"}) {
      assertThatThrownBy(() -> cipher.encrypt(dek(), AAD, p, Set.of(bad)))
          .as(bad)
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void dashTokenAndNonPointersAreRejected() {
    CanonicalJson p = json("{\"list\":[\"a\"]}");
    assertThatThrownBy(() -> cipher.encrypt(dek(), AAD, p, Set.of("/list/-")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> cipher.encrypt(dek(), AAD, p, Set.of("list")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void pointerThatIsAPrefixOfAnotherIsRejected() {
    CanonicalJson p = json("{\"nested\":{\"pin\":\"2\"}}");
    assertThatThrownBy(() -> cipher.encrypt(dek(), AAD, p, Set.of("/nested", "/nested/pin")))
        .isInstanceOf(IllegalArgumentException.class);
    // siblings sharing only a string prefix are fine
    CanonicalJson q = json("{\"a\":\"1\",\"ab\":\"2\"}");
    assertThat(PayloadCipher.redact(dek(), q, Set.of("/a", "/ab")).value()).doesNotContain("\"1\"");
  }

  @Test
  void rejectedPointersWriteNothingAndEscapesStillWork() {
    CanonicalJson p = json("{\"a/b\":\"x\",\"c~d\":\"y\"}");
    String out = PayloadCipher.redact(dek(), p, Set.of("/a~1b", "/c~0d")).value();
    assertThat(out).doesNotContain("\"x\"").doesNotContain("\"y\"");
  }

  @Test
  void redactionHmacDependsOnDekAndValue() {
    CanonicalJson p = json("{\"otp\":\"1\"}");
    byte[] other = dek();
    other[5] ^= 1;
    String a = PayloadCipher.redact(dek(), p, Set.of("/otp")).value();
    assertThat(PayloadCipher.redact(dek(), p, Set.of("/otp")).value()).isEqualTo(a);
    assertThat(PayloadCipher.redact(other, p, Set.of("/otp")).value()).isNotEqualTo(a);
    assertThat(PayloadCipher.redact(dek(), json("{\"otp\":\"2\"}"), Set.of("/otp")).value()).isNotEqualTo(a);
  }

  @Test
  void rootPointerAndBadDekAndOversizePayloadAreRejected() throws Exception {
    CanonicalJson p = json("{\"a\":1}");
    assertThatThrownBy(() -> cipher.encrypt(dek(), AAD, p, Set.of("")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> cipher.encrypt(new byte[16], AAD, p, Set.of()))
        .isInstanceOf(IllegalArgumentException.class);
    CanonicalJson big = json("{\"a\":\"" + "x".repeat(16 * 1024) + "\"}");
    assertThatThrownBy(() -> cipher.encrypt(dek(), AAD, big, Set.of()))
        .isInstanceOf(IllegalArgumentException.class);
    CanonicalJson ok = json("{\"a\":\"" + "x".repeat(16 * 1024 - 8) + "\"}");
    assertThat(ok.utf8().length).isEqualTo(16 * 1024);
    assertThat(cipher.decrypt(dek(), AAD, cipher.encrypt(dek(), AAD, ok, Set.of()))).isEqualTo(ok);
  }

  @Test
  void aadIsTheAdr007Jcs() {
    JsonNode v = AuditGoldenFileTest.golden().get("aadVectors").get(0);
    assertThat(new String(AAD.bytes(), StandardCharsets.UTF_8)).isEqualTo(v.get("canonical").asString());
  }

  @Test
  void goldenVectorsMatch() throws Exception {
    JsonNode redaction = AuditGoldenFileTest.golden().get("redactionVectors").get(0);
    byte[] dek = HexFormat.of().parseHex(redaction.get("dekHex").asString());
    assertThat(HexFormat.of().formatHex(PayloadCipher.redactKey(dek)))
        .isEqualTo(redaction.get("redactKeyHex").asString());
    CanonicalJson src = json("{\"otp\":" + redaction.get("plainCanonical").asString() + "}");
    assertThat(PayloadCipher.redact(dek, src, Set.of("/otp")).toTree().get("otp").toString())
        .isEqualTo(redaction.get("canonical").asString());

    JsonNode v = AuditGoldenFileTest.golden().get("payloadVectors").get(0);
    byte[] nonce = HexFormat.of().parseHex(v.get("nonceHex").asString());
    PayloadAad aad = new PayloadAad(EVENT, "memory.fact.proposed", KEY, 1);
    assertThat(new String(aad.bytes(), StandardCharsets.UTF_8)).isEqualTo(v.get("aadCanonical").asString());
    CanonicalJson plaintext = json(v.get("canonical").asString());
    byte[] stored = cipher.encryptWithNonce(dek, aad, plaintext, nonce);
    assertThat(HexFormat.of().formatHex(stored)).isEqualTo(v.get("storedHex").asString());
    assertThat(Sha256.of(stored).toString()).isEqualTo(v.get("payloadDigest").asString());
    assertThat(cipher.decrypt(dek, aad, stored)).isEqualTo(plaintext);
  }
}
