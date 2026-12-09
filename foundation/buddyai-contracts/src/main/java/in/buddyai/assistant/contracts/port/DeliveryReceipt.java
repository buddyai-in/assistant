package in.buddyai.assistant.contracts.port;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;

import java.time.Instant;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public record DeliveryReceipt(String channelId, DeliveryStatus status, @Nullable String detail, Instant at) {
  private static final Pattern CHANNEL_ID = Pattern.compile("^[a-z0-9-]{1,32}$");

  public DeliveryReceipt {
    pattern("channelId", channelId, CHANNEL_ID);
    nn(status, "status");
    nn(at, "at");
  }
}
