package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.regex.Pattern;

public record WebhookReceived(
    Ulid eventId,
    Instant occurredAt,
    Provenance provenance,
    String webhookId,
    boolean signatureVerified,
    CanonicalJson payload)
    implements Event {
  public static final int MAX_PAYLOAD_BYTES = 1024 * 1024;
  private static final Pattern WEBHOOK_ID = Pattern.compile("^[a-z0-9-]{1,64}$");

  public WebhookReceived {
    EventChecks.base(eventId, occurredAt, provenance);
    if (signatureVerified) {
      EventChecks.trust(provenance, TrustLevel.VERIFIED_SYSTEM, TrustLevel.UNTRUSTED_EXTERNAL);
    } else {
      EventChecks.trust(provenance, TrustLevel.UNTRUSTED_EXTERNAL);
    }
    pattern("webhookId", webhookId, WEBHOOK_ID);
    nn(payload, "payload");
    require(payload.utf8().length <= MAX_PAYLOAD_BYTES, "payload exceeds 1 MiB");
  }
}
