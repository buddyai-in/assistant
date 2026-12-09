package in.buddyai.assistant.contracts.port;

import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.util.Set;

/**
 * Outbound notification channel implemented by each surface (orchestrator-ports-spec section 3).
 * Called from virtual threads; implementations may block on I/O but must honour the timeouts.
 * Implementations must never log notification bodies above CLOUD_OK privacy.
 */
public interface NotificationPort {

  /** Stable id, e.g. "web", "ntfy", "telegram". Matches {@code ^[a-z0-9-]{1,32}$}. */
  String channelId();

  /** Highest privacy class this channel may carry in clear. */
  PrivacyClass privacyCeiling();

  Set<SurfaceFeature> features();

  /**
   * Deliver or queue. Must return within 5 s and must not throw for delivery failures (use
   * REJECTED / UNAVAILABLE). A notification stricter than {@link #privacyCeiling()} must be refused
   * with REJECTED. Idempotent per {@code notificationId}.
   */
  DeliveryReceipt notify(Notification notification);
}
