package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.maxLen;
import static in.buddyai.assistant.contracts.internal.Checks.maxLenOrNull;
import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public record HaStateChanged(
    Ulid eventId,
    Instant occurredAt,
    Provenance provenance,
    String entityId,
    @Nullable String oldState,
    String newState,
    CanonicalJson attributes)
    implements Event {
  private static final Pattern ENTITY = Pattern.compile("^[a-z_]+\\.[a-z0-9_]+$");

  public HaStateChanged {
    EventChecks.base(eventId, occurredAt, provenance);
    EventChecks.trust(provenance, TrustLevel.VERIFIED_SYSTEM);
    pattern("entityId", entityId, ENTITY);
    maxLen("newState", newState, 255);
    maxLenOrNull("oldState", oldState, 255);
    nn(attributes, "attributes");
    require(attributes.isObject(), "attributes must be a JSON object");
  }
}
