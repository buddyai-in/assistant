package in.buddyai.assistant.connector.spi;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Connector health as reported by {@link Connector#health()}. */
public record HealthStatus(State state, @Nullable String detail, Instant checkedAt) {

  public enum State {
    HEALTHY,
    DEGRADED,
    UNHEALTHY
  }

  public HealthStatus {
    Objects.requireNonNull(state, "state");
    Objects.requireNonNull(checkedAt, "checkedAt");
  }
}
