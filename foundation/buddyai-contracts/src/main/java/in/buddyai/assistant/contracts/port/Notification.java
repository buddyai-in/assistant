package in.buddyai.assistant.contracts.port;

import static in.buddyai.assistant.contracts.internal.Checks.copyList;
import static in.buddyai.assistant.contracts.internal.Checks.maxLen;
import static in.buddyai.assistant.contracts.internal.Checks.maxLenOrNull;
import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record Notification(
    Ulid notificationId,
    NotificationPriority priority,
    String title,
    String body,
    PrivacyClass privacy,
    @Nullable String copyText,
    List<NotificationAction> actions,
    @Nullable Ulid relatesTo,
    Instant createdAt,
    @Nullable Instant expiresAt) {

  public Notification {
    nn(notificationId, "notificationId");
    nn(priority, "priority");
    nonBlank("title", title, 120);
    maxLen("body", body, 4000);
    nn(privacy, "privacy");
    maxLenOrNull("copyText", copyText, 16_000);
    actions = copyList("actions", actions);
    require(actions.size() <= 4, "actions must have at most 4 entries");
    nn(createdAt, "createdAt");
    require(expiresAt == null || expiresAt.isAfter(createdAt), "expiresAt must be after createdAt");
  }
}
