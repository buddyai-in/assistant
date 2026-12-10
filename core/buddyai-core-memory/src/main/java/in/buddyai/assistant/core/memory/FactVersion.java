package in.buddyai.assistant.core.memory;

import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One immutable row of {@code fact_versions}. {@code validUntil} is not stored: it is the next
 * version's {@code validFrom} (empty for the newest version). A retracted version is a tombstone.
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
    boolean retracted) {

  public FactVersion {
    Objects.requireNonNull(factId, "factId");
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(trust, "trust");
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(originEventId, "originEventId");
    Objects.requireNonNull(validFrom, "validFrom");
    Objects.requireNonNull(validUntil, "validUntil");
  }
}
