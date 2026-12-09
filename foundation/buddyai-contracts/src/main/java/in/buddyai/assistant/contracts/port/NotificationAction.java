package in.buddyai.assistant.contracts.port;

import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * A button on a notification. {@code deepLink}, if present, is an https URL or one of the app URL
 * schemes. TODO(orchestrator-ports-spec section 2): "https URL on the owner's own host" cannot be
 * checked here because contracts do not know the owner's host; the orchestrator must enforce it.
 */
public record NotificationAction(String actionId, String label, @Nullable String deepLink) {
  private static final Pattern ACTION_ID = Pattern.compile("^[a-z0-9_-]{1,32}$");
  private static final Set<String> APP_SCHEMES = Set.of("buddyai", "whatsapp", "tel", "sms", "mailto");

  public NotificationAction {
    pattern("actionId", actionId, ACTION_ID);
    nonBlank("label", label, 40);
    if (deepLink != null) {
      require(isAllowedLink(deepLink), "deepLink must be an https URL or an app URL (buddyai:, whatsapp:, tel:, sms:, mailto:)");
    }
  }

  private static boolean isAllowedLink(String link) {
    try {
      URI uri = new URI(link);
      String scheme = uri.getScheme();
      if (scheme == null) {
        return false;
      }
      scheme = scheme.toLowerCase(java.util.Locale.ROOT);
      if (scheme.equals("https")) {
        return uri.getHost() != null && uri.getUserInfo() == null;
      }
      return APP_SCHEMES.contains(scheme);
    } catch (URISyntaxException e) {
      return false;
    }
  }
}
