package in.buddyai.assistant.connector.spi;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.tool.ToolName;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** One tool call routed to a connector. {@code approvalId} is set for approved TIER_2 calls. */
public record Invocation(
    ToolName toolName,
    CapabilityId capability,
    CanonicalJson args,
    String idempotencyKey,
    @Nullable Ulid approvalId,
    Instant deadline) {

  public Invocation {
    Objects.requireNonNull(toolName, "toolName");
    Objects.requireNonNull(capability, "capability");
    Objects.requireNonNull(args, "args");
    Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    if (idempotencyKey.isBlank()) {
      throw new IllegalArgumentException("idempotencyKey must not be blank");
    }
    Objects.requireNonNull(deadline, "deadline");
  }
}
