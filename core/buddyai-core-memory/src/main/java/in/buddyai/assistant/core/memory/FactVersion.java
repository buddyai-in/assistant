package in.buddyai.assistant.core.memory;

import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One immutable row of {@code fact_versions}. {@code validUntil} is not stored: it is the next
 * version's {@code validFrom} (empty for the newest version). A retracted version is a tombstone.
 * {@code proposalId} is set when an owner acceptance created the version (ADR-002 T2).
 */
public record FactVersion(
    String factId,
    long version,
    String value,
    TrustLevel trust,
    String source,
    Optional<String> originEventId,
    Instant validFrom,
    Optional<Instant> validUntil,
    boolean retracted,
    Optional<String> proposalId) {

  public FactVersion {
    Objects.requireNonNull(factId, "factId");
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(trust, "trust");
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(originEventId, "originEventId");
    Objects.requireNonNull(validFrom, "validFrom");
    Objects.requireNonNull(validUntil, "validUntil");
    Objects.requireNonNull(proposalId, "proposalId");
  }
}
