package in.buddyai.assistant.contracts.approval;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.require;
import static in.buddyai.assistant.contracts.internal.Checks.secondPrecision;

import in.buddyai.assistant.common.hash.Sha256;
import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.capability.CapabilityCatalog;
import in.buddyai.assistant.contracts.capability.CapabilityFlag;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.tool.ToolName;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public record StandingApproval(
    Ulid standingApprovalId,
    ToolName toolName,
    CapabilityId capability,
    CanonicalJson argsConstraint,
    Sha256Digest pluginHash,
    Instant validFrom,
    Instant expiresAt,
    @Nullable Integer maxUses,
    ApproverPolicy approverPolicy,
    Sha256Digest bindingHash,
    ApprovalGrant grant) {

  public static final Duration MAX_VALIDITY = Duration.ofDays(90);
  private static final Set<CapabilityFlag> FORBIDDEN =
      Set.of(CapabilityFlag.NO_STANDING, CapabilityFlag.STEP_UP, CapabilityFlag.SYSTEM);

  public StandingApproval {
    nn(standingApprovalId, "standingApprovalId");
    nn(toolName, "toolName");
    nn(capability, "capability");
    nn(argsConstraint, "argsConstraint");
    require(argsConstraint.isObject(), "argsConstraint must be a JSON object");
    nn(pluginHash, "pluginHash");
    secondPrecision("validFrom", validFrom);
    secondPrecision("expiresAt", expiresAt);
    require(validFrom.isBefore(expiresAt), "validFrom must be before expiresAt");
    require(!expiresAt.isAfter(validFrom.plus(MAX_VALIDITY)), "validity must not exceed 90 days");
    require(maxUses == null || maxUses >= 1, "maxUses must be null or at least 1");
    nn(approverPolicy, "approverPolicy");
    nn(bindingHash, "bindingHash");
    nn(grant, "grant");
    for (CapabilityFlag f : CapabilityCatalog.get(capability).flags()) {
      require(!FORBIDDEN.contains(f), "capability does not allow standing approvals (" + f + ")");
    }
    require(
        bindingHash.constantTimeEquals(
            Sha256.ofCanonical(
                bindingJson(standingApprovalId, toolName, argsConstraint, pluginHash, validFrom, expiresAt, maxUses, approverPolicy))),
        "bindingHash does not match the recomputed standing binding hash");
    require(grant.approvalId().equals(standingApprovalId), "grant.approvalId must equal standingApprovalId");
    require(grant.bindingHash().constantTimeEquals(bindingHash), "grant.bindingHash must equal bindingHash");
  }

  /** Exact 9-member standing binding of ADR-003, including {@code "v":1}. */
  public CanonicalJson bindingCanonicalJson() {
    return bindingJson(standingApprovalId, toolName, argsConstraint, pluginHash, validFrom, expiresAt, maxUses, approverPolicy);
  }

  /** Builds the standing binding from its parts (also used to compute the hash an approver signs). */
  public static CanonicalJson bindingJson(
      Ulid standingApprovalId,
      ToolName toolName,
      CanonicalJson argsConstraint,
      Sha256Digest pluginHash,
      Instant validFrom,
      Instant expiresAt,
      @Nullable Integer maxUses,
      ApproverPolicy approverPolicy) {
    String json =
        "{\"v\":" + ApprovalBinding.BINDING_VERSION
            + ",\"standingApprovalId\":\"" + standingApprovalId
            + "\",\"toolName\":\"" + toolName
            + "\",\"argsConstraint\":" + argsConstraint.value()
            + ",\"pluginHash\":\"" + pluginHash
            + "\",\"validFrom\":\"" + ApprovalBinding.TIMESTAMP.format(validFrom)
            + "\",\"expiresAt\":\"" + ApprovalBinding.TIMESTAMP.format(expiresAt)
            + "\",\"maxUses\":" + (maxUses == null ? "null" : maxUses.toString())
            + ",\"approverPolicy\":" + approverPolicy.json() + "}";
    return CanonicalJson.of(json);
  }
}
