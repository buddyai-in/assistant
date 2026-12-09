package in.buddyai.assistant.spike.signal;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.contracts.event.AttachmentRef;
import in.buddyai.assistant.contracts.event.MessageReceived;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Maps a signal-cli JSON-RPC {@code receive} notification line to a contracts {@link MessageReceived}.
 * Pure function over text: no signal-cli types are used (GPLv3 isolation).
 * Spike scope: OTP redaction (P4) is not applied here.
 */
public final class SignalEnvelopeMapper {
  private final String connectorId;

  public SignalEnvelopeMapper(String connectorId) {
    this.connectorId = connectorId;
  }

  /** @return the event, or empty for anything that is not an inbound data message (responses, typing, receipts, sync). */
  public Optional<MessageReceived> map(String jsonRpcLine, Ulid eventId, Instant observedAt) {
    JsonNode root = BuddyJson.mapper().readTree(jsonRpcLine);
    if (!"receive".equals(root.path("method").asString(null))) {
      return Optional.empty();
    }
    JsonNode env = root.path("params").path("envelope");
    JsonNode data = env.path("dataMessage");
    if (!data.isObject()) {
      return Optional.empty();
    }
    String sender = firstNonBlank(env.path("sourceUuid").asString(null), env.path("sourceNumber").asString(null),
        env.path("source").asString(null));
    if (sender == null || !env.path("timestamp").canConvertToLong()) {
      return Optional.empty();
    }
    String groupId = data.path("groupInfo").path("groupId").asString(null);
    String conversation = groupId != null ? "group:" + groupId : "dm:" + sender;

    List<AttachmentRef> attachments = new ArrayList<>();
    for (JsonNode a : data.path("attachments")) {
      String id = a.path("id").asString(null);
      if (id != null) {
        attachments.add(new AttachmentRef("signal:att/" + id,
            a.path("contentType").asString("application/octet-stream").toLowerCase(java.util.Locale.ROOT),
            a.path("size").asLong(0)));
      }
    }
    String text = data.path("message").asString("");
    if (text.isEmpty() && attachments.isEmpty()) {
      return Optional.empty(); // reaction, delete, sticker-only etc.
    }
    Provenance prov = new Provenance("connector:" + connectorId, TrustLevel.UNTRUSTED_EXTERNAL,
        PrivacyClass.LOCAL_ONLY, null, observedAt);
    return Optional.of(new MessageReceived(eventId, Instant.ofEpochMilli(env.path("timestamp").asLong()), prov,
        connectorId, conversation, sender, env.path("sourceName").asString(null), text, attachments));
  }

  private static String firstNonBlank(String... v) {
    for (String s : v) {
      if (s != null && !s.isBlank()) {
        return s;
      }
    }
    return null;
  }
}
