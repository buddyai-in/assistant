package in.buddyai.assistant.spike.signal;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.contracts.event.Event;
import in.buddyai.assistant.contracts.event.MessageReceived;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SignalEnvelopeMapperTest {
  private static final Ulid ID = Ulid.parse("01JF8Z5Q4N3XKJ2M7V9T6RWBCD");
  private static final Instant NOW = Instant.parse("2026-12-09T10:00:05Z");
  private final SignalEnvelopeMapper mapper = new SignalEnvelopeMapper("signal");

  private static String fixture(String name) throws IOException {
    try (var in = SignalEnvelopeMapperTest.class.getResourceAsStream("/" + name)) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Test
  void directMessageMapsAndRoundTripsThroughContractsJackson() throws IOException {
    Optional<MessageReceived> out = mapper.map(fixture("receive-envelope.json"), ID, NOW);
    assertThat(out).isPresent();
    MessageReceived m = out.get();
    assertThat(m.connectorId()).isEqualTo("signal");
    assertThat(m.occurredAt()).isEqualTo(Instant.ofEpochMilli(1765274400000L));
    assertThat(m.senderId()).isEqualTo("11111111-2222-4333-8444-555555555555");
    assertThat(m.conversationId()).isEqualTo("dm:11111111-2222-4333-8444-555555555555");
    assertThat(m.senderDisplayName()).isEqualTo("Alice Example");
    assertThat(m.text()).isEqualTo("Hello Yashika, call me at 5");
    assertThat(m.attachments()).singleElement().satisfies(a -> {
      assertThat(a.ref()).isEqualTo("signal:att/att-abc123.png");
      assertThat(a.mediaType()).isEqualTo("image/png");
      assertThat(a.sizeBytes()).isEqualTo(2048);
    });
    assertThat(m.provenance().source()).isEqualTo("connector:signal");
    assertThat(m.provenance().trust()).isEqualTo(TrustLevel.UNTRUSTED_EXTERNAL);
    assertThat(m.provenance().privacy()).isEqualTo(PrivacyClass.LOCAL_ONLY);

    var json = BuddyJson.mapper();
    String s = json.writeValueAsString(m);
    assertThat(s).contains("\"type\":\"message_received\"");
    assertThat(json.readValue(s, Event.class)).isEqualTo(m);
    assertThat(json.readValue(s, MessageReceived.class)).isEqualTo(m);
  }

  @Test
  void groupMessageUsesGroupConversationId() throws IOException {
    MessageReceived m = mapper.map(fixture("receive-envelope-group.json"), ID, NOW).orElseThrow();
    assertThat(m.conversationId()).isEqualTo("group:Z3JvdXAtaWQtZml4dHVyZQ==");
    assertThat(m.attachments()).isEmpty();
  }

  @Test
  void nonDataEnvelopesAreIgnored() throws IOException {
    assertThat(mapper.map(fixture("receive-typing.json"), ID, NOW)).isEmpty();
  }

  @Test
  void rpcResponsesAreIgnored() {
    assertThat(mapper.map("{\"jsonrpc\":\"2.0\",\"result\":\"0.14.0\",\"id\":1}", ID, NOW)).isEmpty();
  }
}
