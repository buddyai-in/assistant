package in.buddyai.assistant.contracts.tool;

import static in.buddyai.assistant.contracts.internal.Checks.maxLenOrNull;
import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.trust.Provenance;
import java.time.Instant;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public record ToolCallResult(
    Ulid proposalId,
    ToolCallStatus status,
    @Nullable CanonicalJson output,
    @Nullable Provenance outputProvenance,
    @Nullable String errorCode,
    @Nullable String errorMessage,
    Instant completedAt) {
  private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,63}$");

  public ToolCallResult {
    nn(proposalId, "proposalId");
    nn(status, "status");
    nn(completedAt, "completedAt");
    maxLenOrNull("errorMessage", errorMessage, 1000);
    if (status == ToolCallStatus.SUCCEEDED) {
      require(output != null, "output is required when SUCCEEDED");
      require(outputProvenance != null, "outputProvenance is required when SUCCEEDED");
      require(errorCode == null, "errorCode must be null when SUCCEEDED");
      require(errorMessage == null, "errorMessage must be null when SUCCEEDED");
    } else {
      require(errorCode != null, "errorCode is required unless SUCCEEDED");
      pattern("errorCode", errorCode, CODE);
    }
  }
}
