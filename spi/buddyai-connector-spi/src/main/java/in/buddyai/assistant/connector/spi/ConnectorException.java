package in.buddyai.assistant.connector.spi;

import java.util.Objects;

/** Failure to start or to obtain a resource; business failures of a call are {@link InvocationOutcome}s. */
public class ConnectorException extends Exception {

  private static final long serialVersionUID = 1L;

  private final String code;

  public ConnectorException(String code, String message) {
    super(message);
    this.code = Objects.requireNonNull(code, "code");
  }

  public ConnectorException(String code, String message, Throwable cause) {
    super(message, cause);
    this.code = Objects.requireNonNull(code, "code");
  }

  /** Stable machine-readable code, e.g. {@code CONFIG_INVALID}. */
  public String code() {
    return code;
  }
}
