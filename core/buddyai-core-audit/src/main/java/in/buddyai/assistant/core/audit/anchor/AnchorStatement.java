package in.buddyai.assistant.core.audit.anchor;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The signed claim: the chain head hash at {@code seq} (ADR-007 section 4). Serialised as JCS
 * {@code {"v":1,"installId","seq","hash","recordedAt","signerKeyId"}}; the signature covers its
 * UTF-8 bytes. {@code recordedAt} is when the anchor was made (epoch millis).
 */
public record AnchorStatement(
    Ulid installId, long seq, Sha256Digest hash, long recordedAt, Ulid signerKeyId) {

  public static final int VERSION = 1;
  private static final Set<String> MEMBERS =
      Set.of("v", "installId", "seq", "hash", "recordedAt", "signerKeyId");

  public AnchorStatement {
    Objects.requireNonNull(installId, "installId");
    Objects.requireNonNull(hash, "hash");
    Objects.requireNonNull(signerKeyId, "signerKeyId");
    if (seq < 1) {
      throw new IllegalArgumentException("seq must be >= 1");
    }
  }

  public CanonicalJson canonical() {
    ObjectNode n = BuddyJson.mapper().createObjectNode();
    n.put("v", VERSION);
    n.put("installId", installId.value());
    n.put("seq", seq);
    n.put("hash", hash.toString());
    n.put("recordedAt", recordedAt);
    n.put("signerKeyId", signerKeyId.value());
    return CanonicalJson.of(n);
  }

  /** The bytes that are signed. */
  public byte[] bytes() {
    return canonical().value().getBytes(StandardCharsets.UTF_8);
  }

  /** Strict parse: exactly the six members, {@code v} = 1. Throws {@link IllegalArgumentException}. */
  public static AnchorStatement parse(byte[] statement) {
    Objects.requireNonNull(statement, "statement");
    try {
      String text = new String(statement, StandardCharsets.UTF_8);
      JsonNode n = BuddyJson.mapper().readTree(text);
      // The signature covers exact bytes: anything but the canonical form (whitespace, reordered
      // or duplicate keys) is rejected.
      if (!CanonicalJson.of(n).value().equals(text)) {
        throw new IllegalArgumentException("anchor statement is not canonical JSON");
      }
      if (!n.isObject() || n.size() != MEMBERS.size()) {
        throw new IllegalArgumentException("anchor statement must have exactly " + MEMBERS);
      }
      for (String m : MEMBERS) {
        if (!n.has(m)) {
          throw new IllegalArgumentException("anchor statement is missing member " + m);
        }
      }
      if (!n.get("v").isIntegralNumber() || n.get("v").asInt() != VERSION) {
        throw new IllegalArgumentException("unsupported anchor statement version");
      }
      if (!n.get("seq").isIntegralNumber() || !n.get("recordedAt").isIntegralNumber()) {
        throw new IllegalArgumentException("seq and recordedAt must be integers");
      }
      return new AnchorStatement(
          Ulid.parse(n.get("installId").asString()),
          n.get("seq").asLong(),
          Sha256Digest.parse(n.get("hash").asString()),
          n.get("recordedAt").asLong(),
          Ulid.parse(n.get("signerKeyId").asString()));
    } catch (IllegalArgumentException e) {
      throw e;
    } catch (RuntimeException e) {
      throw new IllegalArgumentException("not a valid anchor statement", e);
    }
  }
}
