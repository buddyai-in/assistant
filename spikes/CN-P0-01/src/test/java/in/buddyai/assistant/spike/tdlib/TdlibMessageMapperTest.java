package in.buddyai.assistant.spike.tdlib;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.contracts.event.Event;
import in.buddyai.assistant.contracts.event.MessageReceived;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

class TdlibMessageMapperTest {
  private static final Instant NOW = Instant.parse("2026-12-09T12:00:00Z");
  private final TdlibMessageMapper mapper =
      new TdlibMessageMapper("in.buddyai.assistant.connector.telegram", InstantSource.fixed(NOW), new Random(7));

  private static String fixture(String name) throws IOException {
    try (InputStream in = TdlibMessageMapperTest.class.getResourceAsStream("/fixtures/" + name)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void textUpdateMapsAndRoundTripsThroughContractsJackson() throws IOException {
    MessageReceived m = mapper.map(fixture("update_new_message_text.json")).orElseThrow();

    assertThat(m.connectorId()).isEqualTo("in.buddyai.assistant.connector.telegram");
    assertThat(m.conversationId()).isEqualTo("123456789");
    assertThat(m.senderId()).isEqualTo("123456789");
    assertThat(m.senderDisplayName()).isNull(); // not present in the update; needs getUser
    assertThat(m.occurredAt()).isEqualTo(Instant.ofEpochSecond(1765281600L));
    assertThat(m.provenance().source()).isEqualTo("connector:in.buddyai.assistant.connector.telegram");
    assertThat(m.provenance().trust()).isEqualTo(TrustLevel.UNTRUSTED_EXTERNAL);
    assertThat(m.provenance().privacy()).isEqualTo(PrivacyClass.LOCAL_ONLY);
    assertThat(m.attachments()).isEmpty();

    String json = BuddyJson.mapper().writeValueAsString((Event) m);
    assertThat(json).contains("\"type\":\"message_received\"");
    assertThat(BuddyJson.mapper().readValue(json, Event.class)).isEqualTo(m);
  }

  @Test
  void otpIsRedactedBeforeTheEventIsBuilt() throws IOException {
    MessageReceived m = mapper.map(fixture("update_new_message_text.json")).orElseThrow();
    assertThat(m.text()).doesNotContain("482913");
    assertThat(m.text()).isEqualTo("Hi! Your verification code is [REDACTED_OTP]. Lunch at 1?");
    assertThat(BuddyJson.mapper().writeValueAsString((Event) m)).doesNotContain("482913");
  }

  @Test
  void ordinaryNumbersAreNotRedacted() {
    assertThat(OtpRedactor.redact("Meet at 12:30, room 4021, call 5551234")).isEqualTo("Meet at 12:30, room 4021, call 5551234");
    assertThat(OtpRedactor.redact("G-123456 is your Google code")).isEqualTo("G-[REDACTED_OTP] is your Google code");
    assertThat(OtpRedactor.redact("Login code: 12345. Do not share")).isEqualTo("Login code: [REDACTED_OTP]. Do not share");
    assertThat(OtpRedactor.redact("OTP 1234-5678")).isEqualTo("OTP [REDACTED_OTP]");
  }

  @Test
  void photoMapsToAttachmentWithEmptyText() throws IOException {
    MessageReceived m = mapper.map(fixture("update_new_message_photo.json")).orElseThrow();
    assertThat(m.text()).isEmpty();
    assertThat(m.conversationId()).isEqualTo("-1001234567890");
    assertThat(m.attachments()).singleElement().satisfies(a -> {
      assertThat(a.ref()).isEqualTo("tdlib:file/12/AQADlarge"); // largest size, opaque local ref
      assertThat(a.mediaType()).isEqualTo("image/jpeg");
      assertThat(a.sizeBytes()).isEqualTo(204800L);
    });
    assertThat(BuddyJson.mapper().readValue(BuddyJson.mapper().writeValueAsString((Event) m), Event.class)).isEqualTo(m);
  }

  @Test
  void outgoingMessagesAreIgnored() throws IOException {
    assertThat(mapper.map(fixture("update_new_message_outgoing.json"))).isEqualTo(Optional.empty());
  }

  @Test
  void otherUpdateTypesAreIgnoredAndGarbageIsRejected() {
    assertThat(mapper.map("{\"@type\":\"updateUserStatus\"}")).isEmpty();
    assertThatThrownBy(() -> mapper.map("not json")).isInstanceOf(RuntimeException.class);
  }
}
