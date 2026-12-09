package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.Set;

/** Checks shared by all events (contracts-spec section 8). */
final class EventChecks {
  /** The connector's PluginManifest.id. */
  static final java.util.regex.Pattern CONNECTOR_ID =
      java.util.regex.Pattern.compile("^[a-z0-9][a-z0-9.-]{0,63}$");

  private EventChecks() {}

  static void base(Ulid eventId, Instant occurredAt, Provenance provenance) {
    nn(eventId, "eventId");
    nn(occurredAt, "occurredAt");
    nn(provenance, "provenance");
    require(
        provenance.originEventId() == null || provenance.originEventId().equals(eventId),
        "provenance.originEventId must be null or equal eventId");
  }

  static void trust(Provenance provenance, TrustLevel... allowed) {
    require(Set.of(allowed).contains(provenance.trust()), "provenance.trust is not allowed for this event type");
  }

  static void privacyAtLeastLocalOnly(Provenance provenance) {
    require(provenance.privacy().atLeastAsStrictAs(PrivacyClass.LOCAL_ONLY), "provenance.privacy must be at least LOCAL_ONLY");
  }

  static void connectorSource(Provenance provenance, String connectorId) {
    require(provenance.source().equals("connector:" + connectorId), "provenance.source must equal connector:<connectorId>");
  }
}
