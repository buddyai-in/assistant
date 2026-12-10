package in.buddyai.assistant.core.audit.api;

import in.buddyai.assistant.common.json.CanonicalJson;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * One event to record. {@code observedAt} comes from the entry's provenance; {@code recordedAt} is
 * stamped by the log from its injected clock. The payload is metadata only (at most 16 KiB after
 * redaction).
 */
public record AuditEntry(
    AuditEventType type,
    SubjectRef subject,
    Instant observedAt,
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
