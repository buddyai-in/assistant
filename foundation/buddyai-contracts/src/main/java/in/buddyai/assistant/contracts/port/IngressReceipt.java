package in.buddyai.assistant.contracts.port;

import static in.buddyai.assistant.contracts.internal.Checks.nn;

import in.buddyai.assistant.common.id.Ulid;
import org.jspecify.annotations.Nullable;

public record IngressReceipt(Ulid eventId, IngressStatus status, @Nullable String reason) {

  public IngressReceipt {
    nn(eventId, "eventId");
    nn(status, "status");
  }
}
