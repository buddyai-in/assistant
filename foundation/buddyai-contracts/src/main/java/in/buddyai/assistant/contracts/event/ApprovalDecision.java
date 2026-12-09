package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.approval.ApprovalGrant;
import in.buddyai.assistant.contracts.approval.ApprovalOutcome;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record ApprovalDecision(
    Ulid eventId,
    Instant occurredAt,
    Provenance provenance,
    Ulid approvalId,
    ApprovalOutcome outcome,
    @Nullable ApprovalGrant grant)
    implements Event {

  public ApprovalDecision {
    EventChecks.base(eventId, occurredAt, provenance);
    EventChecks.trust(provenance, TrustLevel.TRUSTED_USER);
    nn(approvalId, "approvalId");
    nn(outcome, "outcome");
    require((outcome == ApprovalOutcome.APPROVED) == (grant != null), "grant must be present if and only if outcome is APPROVED");
    require(grant == null || grant.approvalId().equals(approvalId), "grant.approvalId must equal approvalId");
  }
}
