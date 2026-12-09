package in.buddyai.assistant.core.audit.chain;

import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import java.util.Objects;
import tools.jackson.databind.node.ObjectNode;

/** {@code hash = SHA-256(JCS(header))} (ADR-007 section 1). Pure Java, no I/O. */
public final class AuditRecordHasher {

  /** {@code prevHash} of seq 1: 64 zeros. */
  public static final Sha256Digest GENESIS_PREV_HASH = new Sha256Digest(new byte[32]);

  private AuditRecordHasher() {}

  public static CanonicalJson canonicalJson(AuditHeader h) {
    Objects.requireNonNull(h, "header");
    ObjectNode n = BuddyJson.mapper().createObjectNode();
    n.put("v", AuditHeader.VERSION);
    n.put("seq", h.seq());
    n.put("eventId", h.eventId().value());
    n.put("eventType", h.eventType());
    n.put("recordedAt", h.recordedAt());
    n.put("observedAt", h.observedAt());
    n.put("keyId", h.keyId().value());
    n.put("payloadDigest", h.payloadDigest().toString());
    n.put("prevHash", h.prevHash().toString());
    return CanonicalJson.of(n);
  }

  public static Sha256Digest hash(AuditHeader h) {
    return Sha256.ofCanonical(canonicalJson(h));
  }
}
