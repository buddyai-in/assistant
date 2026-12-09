package in.buddyai.assistant.connector.spi;

import java.time.Instant;

/** A leased secret. {@link #value()} is a {@code char[]} so {@link #close()} can zero it. */
public interface SecretLease extends AutoCloseable {

  /** The secret material. Never log, persist or put it in an outcome message. */
  char[] value();

  Instant expiresAt();

  /** Zeroes the value and releases the lease. */
  @Override
  void close();
}
