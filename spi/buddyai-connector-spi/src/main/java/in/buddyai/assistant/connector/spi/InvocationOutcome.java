package in.buddyai.assistant.connector.spi;

import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Result of {@link Connector#invoke}. The variant tells the capability router whether the side effect may have
 * happened (connector-spi-spec sections 5 and 6). Failure codes match {@code ^[A-Z][A-Z0-9_]{1,63}$}; messages
 * must not contain secrets or content classified above the capability's privacy.
 */
public sealed interface InvocationOutcome {

  Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,63}$");

  /** The call succeeded. */
  record Succeeded(CanonicalJson output, PrivacyClass privacy) implements InvocationOutcome {
    public Succeeded {
      Objects.requireNonNull(output, "output");
      Objects.requireNonNull(privacy, "privacy");
    }
  }

  /** Side effect certainly NOT performed: the router may degrade. */
  record Unavailable(String code, String message) implements InvocationOutcome {
    public Unavailable {
      Codes.check(code, message);
    }
  }

  /** Side effect certainly NOT performed: the connector cannot do this: the router may degrade. */
  record Unsupported(String code, String message) implements InvocationOutcome {
    public Unsupported {
      Codes.check(code, message);
    }
  }

  /** Side effect not performed, request invalid or provider rejected it. No degradation. */
  record Failed(String code, String message) implements InvocationOutcome {
    public Failed {
      Codes.check(code, message);
    }
  }

  /** Side effect may have happened. Never retried, never degraded; the owner is notified. */
  record Ambiguous(String code, String message) implements InvocationOutcome {
    public Ambiguous {
      Codes.check(code, message);
    }
  }

  /** Shared validation of outcome codes (not part of the public API). */
  final class Codes {
    private Codes() {}

    static void check(String code, String message) {
      Objects.requireNonNull(code, "code");
      Objects.requireNonNull(message, "message");
      if (!CODE.matcher(code).matches()) {
        throw new IllegalArgumentException("code must match " + CODE.pattern());
      }
    }
  }
}
