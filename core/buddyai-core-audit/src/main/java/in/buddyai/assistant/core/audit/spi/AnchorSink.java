package in.buddyai.assistant.core.audit.spi;

import in.buddyai.assistant.core.audit.anchor.SignedAnchor;
import java.util.Optional;

/**
 * Where signed anchors are kept away from the database (ADR-007 section 4): a directory in P1, the
 * paired second device in P4. {@code publish} must be durable when it returns and must never replace
 * an anchor already published for the same {@code seq}.
 */
public interface AnchorSink {

  /**
   * Stores the anchor durably; throws if it cannot. Throws {@link AnchorSinkUnavailableException}
   * when the sink itself is unreachable.
   */
  void publish(SignedAnchor anchor);

  /**
   * The published anchor with the highest {@code seq}, if any. Signatures are not checked here.
   * An empty result means the sink is reachable and holds nothing; an unreachable sink throws
   * {@link AnchorSinkUnavailableException}, never returns empty.
   */
  Optional<SignedAnchor> latest();
}
