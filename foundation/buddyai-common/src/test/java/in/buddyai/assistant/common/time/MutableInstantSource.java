package in.buddyai.assistant.common.time;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/** Test helper (shipped in the buddyai-common test-jar): an {@link InstantSource} that tests can move. */
public final class MutableInstantSource implements InstantSource {
  private final AtomicReference<Instant> now;

  public MutableInstantSource(Instant start) {
    this.now = new AtomicReference<>(Objects.requireNonNull(start, "start"));
  }

  @Override
  public Instant instant() {
    return now.get();
  }

  public void set(Instant instant) {
    now.set(Objects.requireNonNull(instant, "instant"));
  }

  public void advance(Duration d) {
    Objects.requireNonNull(d, "d");
    now.updateAndGet(i -> i.plus(d));
  }
}
