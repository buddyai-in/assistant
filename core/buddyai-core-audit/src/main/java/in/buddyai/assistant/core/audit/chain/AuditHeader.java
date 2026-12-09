package in.buddyai.assistant.core.audit.chain;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import java.util.Objects;

/**
 * The hashed part of an audit record (ADR-007 section 1). Nine members once {@code v} is added; no
 * subject id.
 *
 * @param payloadDigest SHA-256 over the stored payload bytes {@code nonce || ciphertext || tag}
 * @param prevHash hash of the previous header, or {@link AuditRecordHasher#GENESIS_PREV_HASH} for seq 1
 */
public record AuditHeader(
    long seq,
    Ulid eventId,
    String eventType,
    long recordedAt,
    long observedAt,
    Ulid keyId,
    Sha256Digest payloadDigest,
    Sha256Digest prevHash) {

  public static final int VERSION = 1;

  /** Lowercase dot-separated segments, each {@code [a-z][a-z0-9_]*} (ADR-007 Amendment 1). */
  static final java.util.regex.Pattern EVENT_TYPE =
      java.util.regex.Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*");

  public AuditHeader {
    if (seq < 1) {
      throw new IllegalArgumentException("seq is 1-based");
    }
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(eventType, "eventType");
    if (!EVENT_TYPE.matcher(eventType).matches()) {
      throw new IllegalArgumentException("eventType violates the code grammar: " + eventType);
    }
    Objects.requireNonNull(keyId, "keyId");
    Objects.requireNonNull(payloadDigest, "payloadDigest");
    Objects.requireNonNull(prevHash, "prevHash");
    boolean genesis = prevHash.equals(AuditRecordHasher.GENESIS_PREV_HASH);
    if (seq == 1 && !genesis) {
      throw new IllegalArgumentException("seq 1 requires the genesis prevHash");
    }
    if (seq > 1 && genesis) {
      throw new IllegalArgumentException("only seq 1 may carry the genesis prevHash");
    }
  }
}
