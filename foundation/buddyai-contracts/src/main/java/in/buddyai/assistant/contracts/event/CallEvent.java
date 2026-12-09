package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.maxLenOrNull;
import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record CallEvent(
    Ulid eventId,
    Instant occurredAt,
    Provenance provenance,
    String connectorId,
    String callId,
    CallEventKind kind,
    @Nullable String remoteParty,
    @Nullable String transcriptText)
    implements Event {

  public CallEvent {
    EventChecks.base(eventId, occurredAt, provenance);
    EventChecks.trust(provenance, TrustLevel.UNTRUSTED_EXTERNAL);
    EventChecks.privacyAtLeastLocalOnly(provenance);
    pattern("connectorId", connectorId, EventChecks.CONNECTOR_ID);
    nonBlank("callId", callId, 256);
    maxLenOrNull("remoteParty", remoteParty, 256);
    maxLenOrNull("transcriptText", transcriptText, 65_536);
    nn(kind, "kind");
    require(
        (transcriptText != null) == (kind == CallEventKind.TRANSCRIPT_SEGMENT),
        "transcriptText must be present if and only if kind is TRANSCRIPT_SEGMENT");
    EventChecks.connectorSource(provenance, connectorId);
  }
}
