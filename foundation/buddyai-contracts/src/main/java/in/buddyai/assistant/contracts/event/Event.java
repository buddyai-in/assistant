package in.buddyai.assistant.contracts.event;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.Provenance;
import java.time.Instant;

/** Everything that can wake the orchestrator. The JSON discriminator member is {@code type}. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
  @JsonSubTypes.Type(value = UserMessage.class, name = "user_message"),
  @JsonSubTypes.Type(value = WebhookReceived.class, name = "webhook_received"),
  @JsonSubTypes.Type(value = HaStateChanged.class, name = "ha_state_changed"),
  @JsonSubTypes.Type(value = FrigateDetection.class, name = "frigate_detection"),
  @JsonSubTypes.Type(value = CronFired.class, name = "cron_fired"),
  @JsonSubTypes.Type(value = ApprovalDecision.class, name = "approval_decision"),
  @JsonSubTypes.Type(value = MessageReceived.class, name = "message_received"),
  @JsonSubTypes.Type(value = CallEvent.class, name = "call_event")
})
public sealed interface Event
    permits UserMessage,
        WebhookReceived,
        HaStateChanged,
        FrigateDetection,
        CronFired,
        ApprovalDecision,
        MessageReceived,
        CallEvent {
  Ulid eventId();

  Instant occurredAt();

  Provenance provenance();
}
