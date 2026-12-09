package in.buddyai.assistant.contracts.plugin;

import com.fasterxml.jackson.annotation.JsonProperty;

public enum TosRisk {
  @JsonProperty("none")
  NONE,
  @JsonProperty("gray")
  GRAY,
  @JsonProperty("violates")
  VIOLATES
}
