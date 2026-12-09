package in.buddyai.assistant.contracts.tool;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.regex.Pattern;

/** JSON form is the single string {@code "<pluginId>/<tool>"}. */
public record ToolName(String pluginId, String tool) {
  private static final Pattern PLUGIN_ID = Pattern.compile("^[a-z0-9][a-z0-9.-]{0,63}$");
  private static final Pattern TOOL = Pattern.compile("^[A-Za-z0-9_.-]{1,64}$");

  public ToolName {
    pattern("pluginId", pluginId, PLUGIN_ID);
    pattern("tool", tool, TOOL);
  }

  @JsonCreator
  public static ToolName parse(String s) {
    nn(s, "s");
    int slash = s.indexOf('/');
    if (slash < 0) {
      throw new IllegalArgumentException("tool name must be <pluginId>/<tool>");
    }
    return new ToolName(s.substring(0, slash), s.substring(slash + 1));
  }

  @JsonValue
  @Override
  public String toString() {
    return pluginId + "/" + tool;
  }
}
