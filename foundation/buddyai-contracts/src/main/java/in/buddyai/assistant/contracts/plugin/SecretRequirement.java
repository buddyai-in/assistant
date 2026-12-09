package in.buddyai.assistant.contracts.plugin;

import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;

import java.util.regex.Pattern;

/** Names a secret the plugin needs; never carries a secret value (CLAUDE.md rule 5). */
public record SecretRequirement(String name, String description) {
  private static final Pattern NAME = Pattern.compile("^[a-z][a-z0-9_]{0,63}$");

  public SecretRequirement {
    pattern("name", name, NAME);
    nonBlank("description", description, 512);
  }
}
