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
  public AuditEntry {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(subject, "subject");
    Objects.requireNonNull(observedAt, "observedAt");
    Objects.requireNonNull(payload, "payload");
    neverLogPointers = Set.copyOf(neverLogPointers);
  }
}
