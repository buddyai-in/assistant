package in.buddyai.assistant.connector.spi;

import java.time.Duration;

/** Access to the secrets a connector declared in {@code requiredSecrets}. */
public interface SecretAccess {

  /** Short-lived scoped token/secret handle; callers must not log or persist it. */
  SecretLease lease(String secretName, Duration maxTtl) throws ConnectorException;
}
