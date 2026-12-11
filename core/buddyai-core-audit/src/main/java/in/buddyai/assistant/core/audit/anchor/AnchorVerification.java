package in.buddyai.assistant.core.audit.anchor;

import in.buddyai.assistant.common.hash.Sha256Digest;
import org.jspecify.annotations.Nullable;

/**
 * Outcome of checking the local chain against the latest anchor in the sink.
 *
 * <ul>
 *   <li>{@code VERIFIED}: the anchor is genuine and the local chain agrees with it
 *       ({@code anchorSeq}/{@code anchorHash} are set).
 *   <li>{@code NO_ANCHOR}: the sink is reachable but holds nothing for this install.
 *   <li>{@code SINK_UNAVAILABLE}: the sink could not be reached (an unmounted disk). Nothing was
 *       checked; this is not evidence of anything, and it is not "no anchor".
 *   <li>{@code FAILED}: {@code kind} is {@code ANCHOR_FORGED}, {@code ANCHOR_MISMATCH} or {@code
 *       ANCHOR_ROLLBACK}; lockdown is set and the incident written ({@code incidentId}).
 * </ul>
 */
public record AnchorVerification(
    Status status,
    @Nullable String kind,
    @Nullable Long anchorSeq,
    @Nullable Sha256Digest anchorHash,
    @Nullable Long firstBadSeq,
    String detail,
    @Nullable String incidentId) {

  public enum Status {
    VERIFIED,
    NO_ANCHOR,
    SINK_UNAVAILABLE,
    FAILED
  }

  public boolean failed() {
    return status == Status.FAILED;
  }
}
