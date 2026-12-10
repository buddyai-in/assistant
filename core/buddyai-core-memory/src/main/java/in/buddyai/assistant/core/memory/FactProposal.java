package in.buddyai.assistant.core.memory;

import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** A non-canonical fact proposal awaiting an owner decision (ADR-002). */
public record FactProposal(
    String id,
    String subjectId,
    String entityId,
    String predicate,
    String value,
    TrustLevel trust,
    String source,
    Optional<String> originEventId,
    Instant createdAt) {

  public FactProposal {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(subjectId, "subjectId");
    Objects.requireNonNull(entityId, "entityId");
    Objects.requireNonNull(predicate, "predicate");
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(trust, "trust");
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(originEventId, "originEventId");
    Objects.requireNonNull(createdAt, "createdAt");
  }
}
