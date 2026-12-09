package in.buddyai.assistant.contracts.port;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;

import in.buddyai.assistant.contracts.approval.ApproverFactor;
import java.time.Instant;

/**
 * Identifies an authenticated surface session. {@code lastInteractionAt} feeds the "active session"
 * check of ADR-002 (10-minute window). The orchestrator re-validates it; surfaces cannot assert
 * trust on their own.
 */
public record SessionRef(
    String sessionId, String surfaceId, ApproverFactor authenticatedWith, Instant authenticatedAt, Instant lastInteractionAt) {

  public SessionRef {
    nonBlank("sessionId", sessionId, 128);
    nonBlank("surfaceId", surfaceId, 128);
    nn(authenticatedWith, "authenticatedWith");
    nn(authenticatedAt, "authenticatedAt");
    nn(lastInteractionAt, "lastInteractionAt");
  }
}
