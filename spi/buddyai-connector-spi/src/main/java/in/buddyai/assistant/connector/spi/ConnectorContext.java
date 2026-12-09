package in.buddyai.assistant.connector.spi;

import in.buddyai.assistant.common.json.CanonicalJson;
import java.time.InstantSource;

/** What the host gives a connector at {@link Connector#start}. */
public interface ConnectorContext {

  /** Validated against {@code manifest.configSchema}; never contains secrets. */
  CanonicalJson config();

  /** Thin view over buddyai-secret-client, limited to the manifest's {@code requiredSecrets}. */
  SecretAccess secrets();

  /** For MessageReceived / CallEvent etc. */
  InboundEventSink events();

  InstantSource clock();

  /** Routed to stderr or a file, never stdout (CLAUDE.md rule 4). */
  System.Logger logger();
}
