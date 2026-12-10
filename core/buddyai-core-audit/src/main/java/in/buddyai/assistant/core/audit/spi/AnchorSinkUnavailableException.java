package in.buddyai.assistant.core.audit.spi;

/**
 * The sink cannot be reached at all (for example an unmounted disk). This is not the same as an
 * empty sink: callers must not read it as "no anchors were ever published". It extends
 * {@link IllegalStateException} so code written before this type existed still sees a failure.
 */
public class AnchorSinkUnavailableException extends IllegalStateException {

  private static final long serialVersionUID = 1L;

  public AnchorSinkUnavailableException(String message) {
    super(message);
  }
}
