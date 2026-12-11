package in.buddyai.assistant.core.audit.spi;

/**
 * The newest anchor in the sink exists but cannot be decoded, or its file name disagrees with the
 * seq it carries. This is evidence of tampering or corruption, not an unreachable sink: it must never
 * be retried or skipped. It deliberately does not extend {@link AnchorSinkUnavailableException}.
 */
public class MalformedAnchorException extends IllegalStateException {

  private static final long serialVersionUID = 1L;

  public MalformedAnchorException(String message) {
    super(message);
  }

  public MalformedAnchorException(String message, Throwable cause) {
    super(message, cause);
  }
}
