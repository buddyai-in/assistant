package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.copyList;
import static in.buddyai.assistant.contracts.internal.Checks.maxLen;
import static in.buddyai.assistant.contracts.internal.Checks.maxLenOrNull;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record MessageReceived(
    Ulid eventId,
    Instant occurredAt,
    Provenance provenance,
    String connectorId,
    String conversationId,
    String senderId,
    @Nullable String senderDisplayName,
    String text,
    List<AttachmentRef> attachments)
    implements Event {

  public MessageReceived {
    EventChecks.base(eventId, occurredAt, provenance);
    EventChecks.trust(provenance, TrustLevel.UNTRUSTED_EXTERNAL);
    EventChecks.privacyAtLeastLocalOnly(provenance);
    pattern("connectorId", connectorId, EventChecks.CONNECTOR_ID);
    nonBlank("conversationId", conversationId, 256);
    nonBlank("senderId", senderId, 256);
    maxLenOrNull("senderDisplayName", senderDisplayName, 256);
    maxLen("text", text, 65_536);
    attachments = copyList("attachments", attachments);
    require(!text.isEmpty() || !attachments.isEmpty(), "text may be empty only if attachments are present");
    EventChecks.connectorSource(provenance, connectorId);
  }
}
