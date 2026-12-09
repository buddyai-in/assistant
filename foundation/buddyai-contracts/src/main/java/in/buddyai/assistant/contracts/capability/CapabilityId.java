package in.buddyai.assistant.contracts.capability;

import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.regex.Pattern;

/** Closed set: the constructor rejects ids that are not rows of the ADR-005 catalog. */
public record CapabilityId(String value) {
  private static final Pattern FORMAT = Pattern.compile("^[a-z]+\\.[a-z_]+$");

  public static final CapabilityId MESSAGING_READ = new CapabilityId("messaging.read");
  public static final CapabilityId MESSAGING_DRAFT = new CapabilityId("messaging.draft");
  public static final CapabilityId MESSAGING_SEND = new CapabilityId("messaging.send");
  public static final CapabilityId MESSAGING_ASSISTED_SEND = new CapabilityId("messaging.assisted_send");
  public static final CapabilityId CALL_PLACE = new CapabilityId("call.place");
  public static final CapabilityId CALL_AGENT = new CapabilityId("call.agent");
  public static final CapabilityId CALL_SCREEN = new CapabilityId("call.screen");
  public static final CapabilityId HOME_LIGHT = new CapabilityId("home.light");
  public static final CapabilityId HOME_CLIMATE = new CapabilityId("home.climate");
  public static final CapabilityId HOME_LOCK = new CapabilityId("home.lock");
  public static final CapabilityId HOME_ALARM = new CapabilityId("home.alarm");
  public static final CapabilityId VISION_PERSON_EVENT = new CapabilityId("vision.person_event");
  public static final CapabilityId DEVICE_FILES = new CapabilityId("device.files");
  public static final CapabilityId DEVICE_STATUS = new CapabilityId("device.status");
  public static final CapabilityId DEVICE_CLIPBOARD = new CapabilityId("device.clipboard");
  public static final CapabilityId DEVICE_EXEC = new CapabilityId("device.exec");
  public static final CapabilityId PRESENCE_DETECT = new CapabilityId("presence.detect");
  public static final CapabilityId NOTIFY_PUSH = new CapabilityId("notify.push");
  public static final CapabilityId APPROVE_STRONG = new CapabilityId("approve.strong");

  public CapabilityId {
    pattern("value", value, FORMAT);
    require(CatalogRows.contains(value), "value is not a known capability");
  }

  @JsonCreator
  public static CapabilityId parse(String value) {
    return new CapabilityId(value);
  }

  @JsonValue
  public String json() {
    return value;
  }

  @Override
  public String toString() {
    return value;
  }
}
