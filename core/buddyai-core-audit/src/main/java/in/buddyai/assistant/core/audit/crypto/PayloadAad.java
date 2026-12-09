package in.buddyai.assistant.core.audit.crypto;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import java.util.Objects;
import tools.jackson.databind.node.ObjectNode;

/** GCM additional authenticated data of a record: JCS {@code {eventId,eventType,keyId,seq,v:1}} (ADR-007 section 2). */
public record PayloadAad(Ulid eventId, String eventType, Ulid keyId, long seq) {

  public PayloadAad {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(eventType, "eventType");
    Objects.requireNonNull(keyId, "keyId");
  }

  public CanonicalJson canonicalJson() {
    ObjectNode n = BuddyJson.mapper().createObjectNode();
    n.put("eventId", eventId.value());
    n.put("eventType", eventType);
    n.put("keyId", keyId.value());
    n.put("seq", seq);
    n.put("v", 1);
    return CanonicalJson.of(n);
  }

  public byte[] bytes() {
    return canonicalJson().utf8();
  }
}
