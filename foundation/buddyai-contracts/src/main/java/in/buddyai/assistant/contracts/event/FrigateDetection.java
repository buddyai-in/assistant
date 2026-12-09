package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.copyList;
import static in.buddyai.assistant.contracts.internal.Checks.maxLen;
import static in.buddyai.assistant.contracts.internal.Checks.maxLenOrNull;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record FrigateDetection(
    Ulid eventId,
    Instant occurredAt,
    Provenance provenance,
    String frigateEventId,
    String camera,
    String label,
    double score,
    List<String> zones,
    @Nullable String snapshotRef)
    implements Event {

  public FrigateDetection {
    EventChecks.base(eventId, occurredAt, provenance);
    EventChecks.trust(provenance, TrustLevel.VERIFIED_SYSTEM);
    EventChecks.privacyAtLeastLocalOnly(provenance);
    nonBlank("frigateEventId", frigateEventId, 128);
    nonBlank("camera", camera, 64);
    nonBlank("label", label, 64);
    require(Double.isFinite(score) && score >= 0.0 && score <= 1.0, "score must be finite and in [0,1]");
    zones = copyList("zones", zones);
    require(zones.size() <= 32, "zones must have at most 32 entries");
    for (String z : zones) {
      maxLen("zones[]", z, 64);
    }
    maxLenOrNull("snapshotRef", snapshotRef, 512);
  }
}
