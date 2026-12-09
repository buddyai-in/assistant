package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;

public record UserMessage(
    Ulid eventId, Instant occurredAt, Provenance provenance, String sessionId, String surfaceId, String text)
    implements Event {

  public UserMessage {
    EventChecks.base(eventId, occurredAt, provenance);
    EventChecks.trust(provenance, TrustLevel.TRUSTED_USER);
    nonBlank("sessionId", sessionId, 128);
    nonBlank("surfaceId", surfaceId, 128);
    nonBlank("text", text, 65_536);
  }
}
