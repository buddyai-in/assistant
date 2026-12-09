package in.buddyai.assistant.contracts.plugin;

import com.fasterxml.jackson.annotation.JsonProperty;

public enum Platform {
  @JsonProperty("any")
  ANY,
  @JsonProperty("linux")
  LINUX,
  @JsonProperty("windows")
  WINDOWS,
  @JsonProperty("macos")
  MACOS,
  @JsonProperty("android")
  ANDROID,
  @JsonProperty("ios")
  IOS
}
