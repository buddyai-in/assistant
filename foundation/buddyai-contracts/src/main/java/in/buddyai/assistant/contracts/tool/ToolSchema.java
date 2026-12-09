package in.buddyai.assistant.contracts.tool;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.json.CanonicalJson;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public record ToolSchema(
    String name, String description, CanonicalJson inputSchema, @Nullable CanonicalJson outputSchema) {
  private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9_.-]{1,64}$");

  public ToolSchema {
    pattern("name", name, NAME);
    nonBlank("description", description, 4096);
    nn(inputSchema, "inputSchema");
    require(inputSchema.isObject(), "inputSchema must be a JSON object");
    require(outputSchema == null || outputSchema.isObject(), "outputSchema must be a JSON object");
  }
}
