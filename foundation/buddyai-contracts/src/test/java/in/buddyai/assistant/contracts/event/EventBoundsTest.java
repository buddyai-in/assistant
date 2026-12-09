package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.Fixtures.ID1;
import static in.buddyai.assistant.contracts.Fixtures.T0;
import static in.buddyai.assistant.contracts.Fixtures.prov;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** String bounds of contracts-spec section 8: each field is tested at the limit and limit+1. */
class EventBoundsTest {
  private static final CanonicalJson OBJ = CanonicalJson.of("{}");

  private static String s(int n) {
    return "a".repeat(n);
  }

  private static void bound(Supplier<Object> atLimit, Supplier<Object> over, String what) {
    assertThat(atLimit.get()).as(what + " at limit").isNotNull();
    assertThatThrownBy(over::get).as(what + " over limit").isInstanceOf(IllegalArgumentException.class);
  }

  private static MessageReceived msg(String connector, String conv, String sender, String display) {
    Provenance p = prov("connector:" + connector, TrustLevel.UNTRUSTED_EXTERNAL, PrivacyClass.LOCAL_ONLY, null);
    return new MessageReceived(ID1, T0, p, connector, conv, sender, display, "hi", List.of());
  }

  private static CallEvent call(String connector, String callId, String remote, String transcript) {
    Provenance p = prov("connector:" + connector, TrustLevel.UNTRUSTED_EXTERNAL, PrivacyClass.LOCAL_ONLY, null);
    CallEventKind k = transcript == null ? CallEventKind.ENDED : CallEventKind.TRANSCRIPT_SEGMENT;
    return new CallEvent(ID1, T0, p, connector, callId, k, remote, transcript);
  }

  private static FrigateDetection frigate(String fid, String cam, String label, List<String> zones, String snap) {
    Provenance p = prov("frigate:c", TrustLevel.VERIFIED_SYSTEM, PrivacyClass.LOCAL_ONLY, null);
    return new FrigateDetection(ID1, T0, p, fid, cam, label, 0.5, zones, snap);
  }

  private static HaStateChanged ha(String oldState, String newState) {
    Provenance p = prov("ha:ha", TrustLevel.VERIFIED_SYSTEM, PrivacyClass.CLOUD_OK, null);
    return new HaStateChanged(ID1, T0, p, "light.k", oldState, newState, OBJ);
  }

  @Test
  void connectorIdMustMatchManifestIdRegex() {
    assertThat(msg("a".repeat(64), "c", "s", null)).isNotNull();
    for (String bad : new String[] {"a".repeat(65), "Email", "-x", "", "a b", "a_b"}) {
      assertThatThrownBy(() -> msg(bad, "c", "s", null)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(call("voice.v2-x", "c", null, null)).isNotNull();
    assertThatThrownBy(() -> call("Voice", "c", null, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> call("a".repeat(65), "c", null, null)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void messageReceivedBounds() {
    bound(() -> msg("e", s(256), "s", null), () -> msg("e", s(257), "s", null), "conversationId");
    bound(() -> msg("e", "c", s(256), null), () -> msg("e", "c", s(257), null), "senderId");
    bound(() -> msg("e", "c", "s", s(256)), () -> msg("e", "c", "s", s(257)), "senderDisplayName");
  }

  @Test
  void blankIdentifiersAreRejected() {
    for (String blank : new String[] {"", " ", "\t"}) {
      assertThatThrownBy(() -> msg("e", blank, "s", null)).as("conversationId").isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> msg("e", "c", blank, null)).as("senderId").isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> call("v", blank, null, null)).as("callId").isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> frigate(blank, "c", "l", List.of("z"), null)).as("frigateEventId").isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void callEventBounds() {
    bound(() -> call("v", s(256), null, null), () -> call("v", s(257), null, null), "callId");
    bound(() -> call("v", "c", s(256), null), () -> call("v", "c", s(257), null), "remoteParty");
    bound(() -> call("v", "c", null, s(65_536)), () -> call("v", "c", null, s(65_537)), "transcriptText");
  }

  @Test
  void frigateBounds() {
    List<String> z = List.of("z");
    bound(() -> frigate(s(128), "c", "l", z, null), () -> frigate(s(129), "c", "l", z, null), "frigateEventId");
    bound(() -> frigate("f", s(64), "l", z, null), () -> frigate("f", s(65), "l", z, null), "camera");
    bound(() -> frigate("f", "c", s(64), z, null), () -> frigate("f", "c", s(65), z, null), "label");
    bound(() -> frigate("f", "c", "l", z, s(512)), () -> frigate("f", "c", "l", z, s(513)), "snapshotRef");
    bound(
        () -> frigate("f", "c", "l", Collections.nCopies(32, "z"), null),
        () -> frigate("f", "c", "l", Collections.nCopies(33, "z"), null),
        "zones count");
    bound(() -> frigate("f", "c", "l", List.of(s(64)), null), () -> frigate("f", "c", "l", List.of(s(65)), null), "zone length");
  }

  @Test
  void frigateZonesAndSnapshotRefMustNotBeBlank() {
    for (String blank : new String[] {"", " ", "\t"}) {
      assertThatThrownBy(() -> frigate("f", "c", "l", List.of("ok", blank), null)).as("zone '" + blank + "'")
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> frigate("f", "c", "l", List.of("z"), blank)).as("snapshotRef '" + blank + "'")
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void haStateBounds() {
    assertThatThrownBy(() -> ha("off", null)).isInstanceOf(RuntimeException.class);
    bound(() -> ha(null, s(255)), () -> ha(null, s(256)), "newState");
    bound(() -> ha(s(255), "on"), () -> ha(s(256), "on"), "oldState");
  }
}
