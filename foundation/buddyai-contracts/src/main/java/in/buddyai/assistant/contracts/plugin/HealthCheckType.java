package in.buddyai.assistant.contracts.plugin;

import com.fasterxml.jackson.annotation.JsonProperty;

public enum HealthCheckType {
  @JsonProperty("tool")
  TOOL,
  @JsonProperty("none")
  NONE
}
