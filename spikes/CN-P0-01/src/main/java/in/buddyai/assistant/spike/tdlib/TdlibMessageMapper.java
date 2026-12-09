package in.buddyai.assistant.spike.tdlib;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.contracts.event.AttachmentRef;
import in.buddyai.assistant.contracts.event.MessageReceived;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;
import java.util.random.RandomGenerator;
import tools.jackson.databind.JsonNode;

/**
 * Maps a TDLib {@code updateNewMessage} (td_json / JNI-object field names, snake_case) to a
 * {@link MessageReceived}. Works on the JSON tree so it is independent of the generated TdApi class.
 */
public final class TdlibMessageMapper {
  private final String connectorId;
  private final InstantSource clock;
  private final RandomGenerator rng;

  public TdlibMessageMapper(String connectorId, InstantSource clock, RandomGenerator rng) {
    this.connectorId = connectorId;
    this.clock = clock;
    this.rng = rng;
  }

  /** Empty for outgoing messages and for non-message updates. */
  public Optional<MessageReceived> map(String updateJson) {
    JsonNode root = BuddyJson.mapper().readTree(updateJson);
    if (!"updateNewMessage".equals(root.path("@type").asString(""))) {
      return Optional.empty();
    }
    JsonNode msg = root.path("message");
    if (msg.path("is_outgoing").asBoolean(false)) {
      return Optional.empty();
    }
    JsonNode content = msg.path("content");
    String text = "";
    List<AttachmentRef> attachments = List.of();
    switch (content.path("@type").asString("")) {
      case "messageText" -> text = content.path("text").path("text").asString("");
      case "messagePhoto" -> {
        text = content.path("caption").path("text").asString("");
        attachments = photo(content.path("photo"));
      }
      default -> {
        return Optional.empty(); // unsupported content type in the spike
      }
    }
    JsonNode sender = msg.path("sender_id");
    String senderId =
        sender.has("user_id") ? sender.path("user_id").asString() : sender.path("chat_id").asString();
    Instant occurredAt = Instant.ofEpochSecond(msg.path("date").asLong());
    Ulid id = Ulid.next(clock, rng);
    Provenance prov =
        new Provenance(
            "connector:" + connectorId, TrustLevel.UNTRUSTED_EXTERNAL, PrivacyClass.LOCAL_ONLY, null, clock.instant());
    return Optional.of(
        new MessageReceived(
            id,
            occurredAt,
            prov,
            connectorId,
            msg.path("chat_id").asString(),
            senderId,
            null,
            OtpRedactor.redact(text),
            attachments));
  }

  private static List<AttachmentRef> photo(JsonNode photo) {
    JsonNode best = null;
    for (JsonNode size : photo.path("sizes")) {
      if (best == null || size.path("width").asInt() * size.path("height").asInt()
          > best.path("width").asInt() * best.path("height").asInt()) {
        best = size;
      }
    }
    if (best == null) {
      return List.of();
    }
    JsonNode file = best.path("photo");
    String ref = "tdlib:file/" + file.path("id").asString() + "/" + file.path("remote").path("unique_id").asString();
    return List.of(new AttachmentRef(ref, "image/jpeg", file.path("size").asLong()));
  }
}
