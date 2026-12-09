package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;

public record CronFired(Ulid eventId, Instant occurredAt, Provenance provenance, String jobId, Instant scheduledFor)
    implements Event {

  public CronFired {
    EventChecks.base(eventId, occurredAt, provenance);
    EventChecks.trust(provenance, TrustLevel.VERIFIED_SYSTEM);
    nonBlank("jobId", jobId, 128);
    nn(scheduledFor, "scheduledFor");
  }
}
