package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.Fixtures.ID1;
import static in.buddyai.assistant.contracts.Fixtures.ID2;
import static in.buddyai.assistant.contracts.Fixtures.ID3;
import static in.buddyai.assistant.contracts.Fixtures.T0;
import static in.buddyai.assistant.contracts.Fixtures.prov;
import static in.buddyai.assistant.contracts.Fixtures.roundTrip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.approval.ApprovalGrant;
import in.buddyai.assistant.contracts.approval.ApprovalOutcome;
import in.buddyai.assistant.contracts.approval.ApproverFactor;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.Provenance;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;

class EventTest {
  private static final CanonicalJson OBJ = CanonicalJson.of("{\"k\":1}");
  private static final Sha256Digest HASH =
      Sha256Digest.parse("sha256:e5853e9e19d087042c8de626d3b934de77aca5eacf4a7784f48d70473757af6f");

  // provenance helpers keyed by trust/privacy
  private static Provenance user() { return prov("surface:web", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null); }
  private static Provenance sys(PrivacyClass p) { return prov("ha:ha", TrustLevel.VERIFIED_SYSTEM, p, null); }
  private static Provenance ext(String connector, PrivacyClass p) { return prov("connector:" + connector, TrustLevel.UNTRUSTED_EXTERNAL, p, null); }

  private static UserMessage userMessage() { return new UserMessage(ID1, T0, user(), "s1", "web", "hello"); }
  private static WebhookReceived webhook(boolean verified, TrustLevel trust) {
    return new WebhookReceived(ID1, T0, prov("webhook:gh", trust, PrivacyClass.CLOUD_OK, null), "gh-hook", verified, OBJ);
  }
  private static HaStateChanged ha() { return new HaStateChanged(ID1, T0, sys(PrivacyClass.CLOUD_OK), "light.kitchen", null, "on", OBJ); }
  private static FrigateDetection frigate(double score, PrivacyClass p) {
    return new FrigateDetection(ID1, T0, prov("frigate:cam1", TrustLevel.VERIFIED_SYSTEM, p, null), "f-1", "front", "person", score, List.of("porch"), null);
  }
  private static CronFired cron() { return new CronFired(ID1, T0, prov("cron:daily", TrustLevel.VERIFIED_SYSTEM, PrivacyClass.CLOUD_OK, null), "daily", T0); }
  private static ApprovalGrant grant(Ulid approvalId) {
    return new ApprovalGrant(approvalId, HASH, ApproverFactor.NATIVE_DEVICE_KEY, "cred", "c2ln", null, null, T0);
  }
  private static ApprovalDecision decision(ApprovalOutcome o, ApprovalGrant g) { return new ApprovalDecision(ID3, T0, user(), ID2, o, g); }
  private static MessageReceived message(String text, List<AttachmentRef> atts, Provenance p, String connectorId) {
    return new MessageReceived(ID1, T0, p, connectorId, "conv", "sender", null, text, atts);
  }
  private static CallEvent call(CallEventKind k, String transcript) {
    return new CallEvent(ID1, T0, ext("voice", PrivacyClass.LOCAL_ONLY), "voice", "call-1", k, null, transcript);
  }

  private static final AttachmentRef ATT = new AttachmentRef("local:att/1", "image/png", 10);

  @Test
  void everySubtypeRoundTripsWithTypeDiscriminator() {
    record Case(Event event, String type) {}
    List<Case> cases =
        List.of(
            new Case(userMessage(), "user_message"),
            new Case(webhook(true, TrustLevel.VERIFIED_SYSTEM), "webhook_received"),
            new Case(ha(), "ha_state_changed"),
            new Case(frigate(0.5, PrivacyClass.LOCAL_ONLY), "frigate_detection"),
            new Case(cron(), "cron_fired"),
            new Case(decision(ApprovalOutcome.APPROVED, grant(ID2)), "approval_decision"),
            new Case(message("hi", List.of(ATT), ext("email", PrivacyClass.LOCAL_ONLY), "email"), "message_received"),
            new Case(call(CallEventKind.TRANSCRIPT_SEGMENT, "hello"), "call_event"));
    assertThat(cases).hasSize(8);
    var m = BuddyJson.mapper();
    for (Case c : cases) {
      String json = roundTrip(c.event());
      assertThat(json).contains("\"type\":\"" + c.type() + "\"");
      // polymorphic read through the sealed interface
      assertThat(m.readValue(json, Event.class)).isEqualTo(c.event());
    }
  }

  @Test
  void unknownOrMissingTypeFails() {
    var m = BuddyJson.mapper();
    String json = BuddyJson.mapper().writeValueAsString(cron());
    assertThatThrownBy(() -> m.readValue(json.replace("cron_fired", "cron_exploded"), Event.class)).isInstanceOf(JacksonException.class);
    assertThatThrownBy(() -> m.readValue(json.replace("\"type\":\"cron_fired\",", ""), Event.class)).isInstanceOf(JacksonException.class);
  }

  @Test
  void deserializationRunsInvariants() {
    var m = BuddyJson.mapper();
    String json = m.writeValueAsString(userMessage());
    String untrusted = json.replace("TRUSTED_USER", "UNTRUSTED_EXTERNAL");
    assertThatThrownBy(() -> m.readValue(untrusted, Event.class)).isInstanceOf(RuntimeException.class);
  }

  @Test
  void provenanceOriginMustBeNullOrEventId() {
    Provenance own = prov("surface:web", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, ID1);
    assertThat(new UserMessage(ID1, T0, own, "s", "w", "t")).isNotNull();
    Provenance other = prov("surface:web", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, ID2);
    assertThatThrownBy(() -> new UserMessage(ID1, T0, other, "s", "w", "t")).isInstanceOf(IllegalArgumentException.class);
  }

  // ---- UserMessage

  @Test
  void userMessageRules() {
    for (TrustLevel t : new TrustLevel[] {TrustLevel.VERIFIED_SYSTEM, TrustLevel.UNTRUSTED_EXTERNAL}) {
      assertThatThrownBy(() -> new UserMessage(ID1, T0, prov("surface:web", t, PrivacyClass.CLOUD_OK, null), "s", "w", "t")).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new UserMessage(ID1, T0, user(), "s", "w", " ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new UserMessage(ID1, T0, user(), "s", "w", "t".repeat(65_537))).isInstanceOf(IllegalArgumentException.class);
    assertThat(new UserMessage(ID1, T0, user(), "s", "w", "t".repeat(65_536))).isNotNull();
    assertThatThrownBy(() -> new UserMessage(ID1, T0, user(), "", "w", "t")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new UserMessage(ID1, T0, user(), "s".repeat(129), "w", "t")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new UserMessage(ID1, T0, user(), "s", "", "t")).isInstanceOf(IllegalArgumentException.class);
    // privacy "any"
    for (PrivacyClass p : PrivacyClass.values()) {
      assertThat(new UserMessage(ID1, T0, prov("surface:web", TrustLevel.TRUSTED_USER, p, null), "s", "w", "t")).isNotNull();
    }
  }

  // ---- WebhookReceived

  @Test
  void webhookTrustRules() {
    assertThat(webhook(true, TrustLevel.VERIFIED_SYSTEM)).isNotNull();
    assertThat(webhook(true, TrustLevel.UNTRUSTED_EXTERNAL)).isNotNull();
    assertThat(webhook(false, TrustLevel.UNTRUSTED_EXTERNAL)).isNotNull();
    assertThatThrownBy(() -> webhook(false, TrustLevel.VERIFIED_SYSTEM)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> webhook(true, TrustLevel.TRUSTED_USER)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> webhook(false, TrustLevel.TRUSTED_USER)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void webhookIdAndPayloadLimit() {
    Provenance p = prov("webhook:gh", TrustLevel.UNTRUSTED_EXTERNAL, PrivacyClass.CLOUD_OK, null);
    for (String bad : new String[] {"", "UPPER", "has_underscore", "a".repeat(65)}) {
      assertThatThrownBy(() -> new WebhookReceived(ID1, T0, p, bad, false, OBJ)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    String atLimit = "\"" + "x".repeat(1024 * 1024 - 2) + "\"";
    assertThat(new WebhookReceived(ID1, T0, p, "ok", false, CanonicalJson.of(atLimit))).isNotNull();
    String over = "\"" + "x".repeat(1024 * 1024 - 1) + "\"";
    assertThatThrownBy(() -> new WebhookReceived(ID1, T0, p, "ok", false, CanonicalJson.of(over))).isInstanceOf(IllegalArgumentException.class);
  }

  // ---- HaStateChanged

  @Test
  void haRules() {
    for (TrustLevel t : new TrustLevel[] {TrustLevel.TRUSTED_USER, TrustLevel.UNTRUSTED_EXTERNAL}) {
      assertThatThrownBy(() -> new HaStateChanged(ID1, T0, prov("ha:ha", t, PrivacyClass.CLOUD_OK, null), "light.k", null, "on", OBJ)).isInstanceOf(IllegalArgumentException.class);
    }
    for (String bad : new String[] {"light", "Light.kitchen", "light.Kitchen", "a.b.c", "light.kit-chen", ""}) {
      assertThatThrownBy(() -> new HaStateChanged(ID1, T0, sys(PrivacyClass.CLOUD_OK), bad, null, "on", OBJ)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new HaStateChanged(ID1, T0, sys(PrivacyClass.CLOUD_OK), "light.k", null, "on", CanonicalJson.of("[]"))).isInstanceOf(IllegalArgumentException.class);
    assertThat(new HaStateChanged(ID1, T0, sys(PrivacyClass.NEVER_LOG), "light.k", "off", "on", OBJ)).isNotNull();
  }

  // ---- FrigateDetection

  @Test
  void frigateRules() {
    assertThatThrownBy(() -> frigate(0.5, PrivacyClass.CLOUD_OK)).isInstanceOf(IllegalArgumentException.class);
    assertThat(frigate(0.5, PrivacyClass.NEVER_LOG)).isNotNull();
    assertThat(frigate(0.0, PrivacyClass.LOCAL_ONLY)).isNotNull();
    assertThat(frigate(1.0, PrivacyClass.LOCAL_ONLY)).isNotNull();
    for (double bad : new double[] {-0.01, 1.01, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
      assertThatThrownBy(() -> frigate(bad, PrivacyClass.LOCAL_ONLY)).as(String.valueOf(bad)).isInstanceOf(IllegalArgumentException.class);
    }
    Provenance p = prov("frigate:cam1", TrustLevel.VERIFIED_SYSTEM, PrivacyClass.LOCAL_ONLY, null);
    assertThatThrownBy(() -> new FrigateDetection(ID1, T0, p, "f", " ", "person", 0.5, List.of(), null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new FrigateDetection(ID1, T0, p, "f", "front", "", 0.5, List.of(), null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new FrigateDetection(ID1, T0, prov("frigate:c", TrustLevel.UNTRUSTED_EXTERNAL, PrivacyClass.LOCAL_ONLY, null), "f", "c", "l", 0.5, List.of(), null)).isInstanceOf(IllegalArgumentException.class);
    var zones = new java.util.ArrayList<>(List.of("a"));
    var ev = new FrigateDetection(ID1, T0, p, "f", "front", "person", 0.5, zones, "snap:1");
    zones.add("b");
    assertThat(ev.zones()).containsExactly("a");
    assertThatThrownBy(() -> ev.zones().add("x")).isInstanceOf(UnsupportedOperationException.class);
  }

  // ---- CronFired

  @Test
  void cronRules() {
    Supplier<Provenance> sysCron = () -> prov("cron:daily", TrustLevel.VERIFIED_SYSTEM, PrivacyClass.CLOUD_OK, null);
    assertThatThrownBy(() -> new CronFired(ID1, T0, sysCron.get(), "", T0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CronFired(ID1, T0, sysCron.get(), "j".repeat(129), T0)).isInstanceOf(IllegalArgumentException.class);
    assertThat(new CronFired(ID1, T0, sysCron.get(), "j".repeat(128), T0)).isNotNull();
    assertThatThrownBy(() -> new CronFired(ID1, T0, prov("cron:d", TrustLevel.TRUSTED_USER, PrivacyClass.CLOUD_OK, null), "j", T0)).isInstanceOf(IllegalArgumentException.class);
  }

  // ---- ApprovalDecision

  @Test
  void approvalDecisionRules() {
    assertThat(decision(ApprovalOutcome.APPROVED, grant(ID2))).isNotNull();
    assertThat(decision(ApprovalOutcome.DENIED, null)).isNotNull();
    assertThatThrownBy(() -> decision(ApprovalOutcome.APPROVED, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> decision(ApprovalOutcome.DENIED, grant(ID2))).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> decision(ApprovalOutcome.APPROVED, grant(ID1))).isInstanceOf(IllegalArgumentException.class);
    roundTrip(decision(ApprovalOutcome.DENIED, null));
    for (TrustLevel t : new TrustLevel[] {TrustLevel.VERIFIED_SYSTEM, TrustLevel.UNTRUSTED_EXTERNAL}) {
      assertThatThrownBy(() -> new ApprovalDecision(ID3, T0, prov("surface:web", t, PrivacyClass.CLOUD_OK, null), ID2, ApprovalOutcome.DENIED, null)).isInstanceOf(IllegalArgumentException.class);
    }
  }

  // ---- MessageReceived / AttachmentRef

  @Test
  void messageReceivedRules() {
    Provenance ok = ext("email", PrivacyClass.LOCAL_ONLY);
    assertThat(message("hi", List.of(), ok, "email")).isNotNull();
    assertThat(message("", List.of(ATT), ok, "email")).isNotNull();
    assertThatThrownBy(() -> message("", List.of(), ok, "email")).isInstanceOf(IllegalArgumentException.class);
    assertThat(message("t".repeat(65_536), List.of(), ok, "email")).isNotNull();
    assertThatThrownBy(() -> message("t".repeat(65_537), List.of(), ok, "email")).isInstanceOf(IllegalArgumentException.class);
    // trust and privacy
    assertThatThrownBy(() -> message("hi", List.of(), prov("connector:email", TrustLevel.VERIFIED_SYSTEM, PrivacyClass.LOCAL_ONLY, null), "email")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> message("hi", List.of(), ext("email", PrivacyClass.CLOUD_OK), "email")).isInstanceOf(IllegalArgumentException.class);
    assertThat(message("hi", List.of(), ext("email", PrivacyClass.NEVER_LOG), "email")).isNotNull();
    // source must be connector:<connectorId>
    assertThatThrownBy(() -> message("hi", List.of(), ext("email", PrivacyClass.LOCAL_ONLY), "sms")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> message("hi", List.of(), prov("plugin:email", TrustLevel.UNTRUSTED_EXTERNAL, PrivacyClass.LOCAL_ONLY, null), "email")).isInstanceOf(IllegalArgumentException.class);
    var atts = new java.util.ArrayList<>(List.of(ATT));
    var ev = message("hi", atts, ok, "email");
    atts.clear();
    assertThat(ev.attachments()).hasSize(1);
  }

  @Test
  void attachmentRefRules() {
    assertThat(new AttachmentRef("r".repeat(512), "application/vnd.api+json", 0)).isNotNull();
    assertThatThrownBy(() -> new AttachmentRef("r".repeat(513), "image/png", 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new AttachmentRef("", "image/png", 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new AttachmentRef("r", "image/png", -1)).isInstanceOf(IllegalArgumentException.class);
    for (String bad : new String[] {"png", "Image/png", "image/", "/png", "image/png; charset=x", "image png/x"}) {
      assertThatThrownBy(() -> new AttachmentRef("r", bad, 1)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new AttachmentRef("https://user:pw@host/file", "image/png", 1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new AttachmentRef("https://token@host/file", "image/png", 1)).isInstanceOf(IllegalArgumentException.class);
    assertThat(new AttachmentRef("https://host/file?a=b@c", "image/png", 1)).isNotNull();
    roundTrip(ATT);
  }

  // ---- CallEvent

  @Test
  void callEventRules() {
    for (CallEventKind k : CallEventKind.values()) {
      if (k == CallEventKind.TRANSCRIPT_SEGMENT) {
        assertThat(call(k, "words")).isNotNull();
        assertThatThrownBy(() -> call(k, null)).isInstanceOf(IllegalArgumentException.class);
      } else {
        assertThat(call(k, null)).isNotNull();
        assertThatThrownBy(() -> call(k, "words")).as(k.name()).isInstanceOf(IllegalArgumentException.class);
      }
    }
    assertThatThrownBy(() -> new CallEvent(ID1, T0, ext("voice", PrivacyClass.CLOUD_OK), "voice", "c", CallEventKind.ENDED, null, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CallEvent(ID1, T0, prov("connector:voice", TrustLevel.VERIFIED_SYSTEM, PrivacyClass.LOCAL_ONLY, null), "voice", "c", CallEventKind.ENDED, null, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CallEvent(ID1, T0, ext("voice", PrivacyClass.LOCAL_ONLY), "other", "c", CallEventKind.ENDED, null, null)).isInstanceOf(IllegalArgumentException.class);
  }
}
