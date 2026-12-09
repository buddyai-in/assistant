package in.buddyai.assistant.contracts.tool;

import static in.buddyai.assistant.contracts.internal.Checks.maxLen;
import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.capability.CapabilityCatalog;
import in.buddyai.assistant.contracts.capability.CapabilityFlag;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.trust.Taint;
import java.time.Instant;
import java.util.regex.Pattern;

/**
 * An LLM-originated proposal. It deliberately has no tier field: the tier is computed by policy and
 * never claimed by the LLM (contracts-spec section 5).
 */
public record ToolCallProposal(
    Ulid proposalId,
    Ulid triggerEventId,
    ToolName toolName,
    CapabilityId capability,
    CanonicalJson args,
    Taint taint,
    String rationale,
    String idempotencyKey,
    Instant proposedAt) {
  public static final int MAX_ARGS_BYTES = 256 * 1024;
  private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9._:-]{1,128}$");

  public ToolCallProposal {
    nn(proposalId, "proposalId");
    nn(triggerEventId, "triggerEventId");
    nn(toolName, "toolName");
    nn(capability, "capability");
    nn(args, "args");
    require(args.isObject(), "args must be a JSON object");
    require(args.utf8().length <= MAX_ARGS_BYTES, "args exceeds 256 KiB");
    nn(taint, "taint");
    require(
        !CapabilityCatalog.get(capability).flags().contains(CapabilityFlag.SYSTEM),
        "capability is a SYSTEM capability and cannot be proposed");
    maxLen("rationale", rationale, 2000);
    pattern("idempotencyKey", idempotencyKey, KEY);
    nn(proposedAt, "proposedAt");
  }
}
