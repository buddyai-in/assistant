package in.buddyai.assistant.core.audit.api;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * One event to record. {@code observedAt} comes from the entry's provenance; {@code recordedAt} is
 * stamped by the log from its injected clock. The payload is metadata only (at most 16 KiB after
 * redaction). {@code correlationId} may be null; when set it is stored only inside the encrypted
 * payload (ADR-007 Amendment 2), and the producer's payload must not use that member name.
 */
public record AuditEntry(
    AuditEventType type,
    SubjectRef subject,
    Instant observedAt,
    /* nullable */ Ulid correlationId,
    CanonicalJson payload,
    Set<String> neverLogPointers) {
  /** Largest canonical payload (UTF-8 JCS bytes, after redaction and correlation id), 16 KiB. */
  public static final int MAX_PAYLOAD_BYTES = 16 * 1024;

  /** An entry with no correlation id and no {@code NEVER_LOG} fields. */
  public static AuditEntry of(
      AuditEventType type, SubjectRef subject, Instant observedAt, CanonicalJson payload) {
    return new AuditEntry(type, subject, observedAt, null, payload, Set.of());
  }

  public AuditEntry {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(subject, "subject");
    Objects.requireNonNull(observedAt, "observedAt");
    Objects.requireNonNull(payload, "payload");
    neverLogPointers = Set.copyOf(neverLogPointers);
  }
}
