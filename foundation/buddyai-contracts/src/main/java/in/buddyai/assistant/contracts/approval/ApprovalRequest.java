package in.buddyai.assistant.contracts.approval;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.capability.CapabilityCatalog;
import in.buddyai.assistant.contracts.capability.CapabilityFlag;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.risk.RiskTier;
import in.buddyai.assistant.contracts.trust.Taint;
import java.time.Duration;
import java.time.Instant;

public record ApprovalRequest(
    Ulid approvalId,
    Ulid proposalId,
    CapabilityId capability,
    RiskTier tier,
    ApprovalBinding binding,
    Sha256Digest bindingHash,
    String humanSummary,
    Taint taint,
    Instant createdAt) {

  public static final Duration MAX_TTL = Duration.ofMinutes(15);

  public ApprovalRequest {
    nn(approvalId, "approvalId");
    nn(proposalId, "proposalId");
    nn(capability, "capability");
    nn(tier, "tier");
    nn(binding, "binding");
    nn(bindingHash, "bindingHash");
    nn(taint, "taint");
    nn(createdAt, "createdAt");
    require(approvalId.equals(binding.approvalId()), "approvalId must equal binding.approvalId");
    require(bindingHash.constantTimeEquals(binding.hash()), "bindingHash does not match the recomputed binding hash");
    require(tier == RiskTier.TIER_2_EXTERNAL_OR_PHYSICAL, "tier must be TIER_2_EXTERNAL_OR_PHYSICAL");
    require(createdAt.isBefore(binding.expiresAt()), "createdAt must be before binding.expiresAt");
    require(
        Duration.between(createdAt, binding.expiresAt()).compareTo(MAX_TTL) <= 0,
        "binding.expiresAt must be at most 15 minutes after createdAt");
    nonBlank("humanSummary", humanSummary, 500);
    if (CapabilityCatalog.get(capability).flags().contains(CapabilityFlag.STEP_UP)) {
      require(binding.approverPolicy().stepUpRequired(), "capability requires stepUpRequired in the approver policy");
    }
  }
}
