package in.buddyai.assistant.connector.spi;

import in.buddyai.assistant.contracts.plugin.PluginManifest;

/**
 * Implemented by each connector; the SDK adapts it to an MCP server (connector-spi-spec section 5).
 *
 * <p>{@link #invoke} must be idempotent per {@link Invocation#idempotencyKey()}, must respect the deadline, and
 * never throws for business failures (they are {@link InvocationOutcome}s).
 */
public interface Connector extends AutoCloseable {

  /** Must equal {@code buddyai-manifest.json}. */
  PluginManifest manifest();

  void start(ConnectorContext context) throws ConnectorException;

  /** Fast, no side effects. */
  HealthStatus health();

  /** Never throws for business failures. */
  InvocationOutcome invoke(Invocation invocation);

  @Override
  void close();
}
