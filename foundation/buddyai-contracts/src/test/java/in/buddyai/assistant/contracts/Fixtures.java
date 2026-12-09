package in.buddyai.assistant.contracts;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;

/** Shared test fixtures. */
public final class Fixtures {
  private Fixtures() {}

  public static final Instant T0 = Instant.parse("2026-12-09T10:00:00Z");
  public static final Ulid ID1 = Ulid.parse("01JF8Z5Q4N3XKJ2M7V9T6RWBCD");
  public static final Ulid ID2 = Ulid.parse("01JF8Z5Q4N3XKJ2M7V9T6RWBCE");
  public static final Ulid ID3 = Ulid.parse("01JF8Z7A2B3C4D5E6F7G8H9J0K");

  public static Provenance prov(String source, TrustLevel trust, PrivacyClass privacy, Ulid origin) {
    return new Provenance(source, trust, privacy, origin, T0);
  }

  public static Provenance user() {
    return prov("surface:web", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null);
  }

  public static Provenance system() {
    return prov("core:orchestrator", TrustLevel.VERIFIED_SYSTEM, PrivacyClass.CLOUD_OK, null);
  }

  public static Provenance external() {
    return prov("connector:email", TrustLevel.UNTRUSTED_EXTERNAL, PrivacyClass.LOCAL_ONLY, null);
  }

  /** serialize, deserialize, assert equals; returns the JSON for further assertions. */
  public static <T> String roundTrip(T value) {
    var m = BuddyJson.mapper();
    String json = m.writeValueAsString(value);
    @SuppressWarnings("unchecked")
    Class<T> type = (Class<T>) value.getClass();
    assertThat(m.readValue(json, type)).isEqualTo(value);
    return json;
  }
}
