package in.buddyai.assistant.contracts.plugin;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** {@code tool} is omitted from JSON when null (the manifest schema forbids the member for NONE). */
public record HealthCheckSpec(
    HealthCheckType type,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String tool,
    int intervalSeconds,
    int timeoutSeconds) {
  private static final Pattern TOOL = Pattern.compile("^[A-Za-z0-9_.-]{1,64}$");

  public HealthCheckSpec {
    nn(type, "type");
    if (type == HealthCheckType.TOOL) {
      require(tool != null, "tool is required when type is TOOL");
      pattern("tool", tool, TOOL);
    } else {
      require(tool == null, "tool must be null when type is NONE");
    }
    require(intervalSeconds >= 10 && intervalSeconds <= 3600, "intervalSeconds must be in 10..3600");
    require(timeoutSeconds >= 1 && timeoutSeconds <= 60, "timeoutSeconds must be in 1..60");
    require(timeoutSeconds < intervalSeconds, "timeoutSeconds must be less than intervalSeconds");
  }
}
