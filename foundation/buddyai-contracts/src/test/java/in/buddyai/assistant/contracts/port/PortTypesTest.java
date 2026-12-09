package in.buddyai.assistant.contracts.port;

import static in.buddyai.assistant.contracts.Fixtures.ID1;
import static in.buddyai.assistant.contracts.Fixtures.ID2;
import static in.buddyai.assistant.contracts.Fixtures.T0;
import static in.buddyai.assistant.contracts.Fixtures.roundTrip;
import static in.buddyai.assistant.contracts.Fixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.contracts.approval.ApprovalRequest;
import in.buddyai.assistant.contracts.approval.ApproverFactor;
import in.buddyai.assistant.contracts.event.Event;
import in.buddyai.assistant.contracts.event.UserMessage;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PortTypesTest {

  private static Notification notification(String title, String body, String copyText, List<NotificationAction> actions) {
    return new Notification(ID1, NotificationPriority.NORMAL, title, body, PrivacyClass.LOCAL_ONLY, copyText, actions, null, T0, null);
  }

  // ---- NotificationAction

  @Test
  void actionIdAndLabel() {
    assertThat(new NotificationAction("ok_1-a", "Open", null)).isNotNull();
    assertThat(new NotificationAction("a".repeat(32), "x".repeat(40), null)).isNotNull();
    for (String bad : new String[] {"", "A", "has space", "a".repeat(33), "dot.id"}) {
      assertThatThrownBy(() -> new NotificationAction(bad, "l", null)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new NotificationAction("a", " ", null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotificationAction("a", "x".repeat(41), null)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void deepLinkAllowList() {
    for (String ok : new String[] {"https://home.tailnet.ts.net/approvals/1", "buddyai:open?id=1", "whatsapp://send?phone=1",
        "tel:+911234567890", "sms:+911234567890", "mailto:a@example.com",
        "HTTPS://home.tailnet.ts.net/x", "TEL:+911234567890", "BuddyAI:open", "Mailto:a@example.com"}) {
      assertThat(new NotificationAction("a", "l", ok).deepLink()).isEqualTo(ok);
    }
    for (String bad : new String[] {"http://home.example/x", "javascript:alert(1)", "ftp://x/y", "file:///etc/passwd",
        "https://user:pw@host/x", "https://token@host/x", "/relative/path", "not a url", "https:///nohost", "data:text/html,hi"}) {
      assertThatThrownBy(() -> new NotificationAction("a", "l", bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void actionRoundTrip() {
    roundTrip(new NotificationAction("open", "Open", "buddyai:open"));
    roundTrip(new NotificationAction("open", "Open", null));
  }

  // ---- Notification

  @Test
  void notificationInvariants() {
    assertThat(notification("t", "", null, List.of())).isNotNull();
    assertThat(notification("t".repeat(120), "b".repeat(4000), "c".repeat(16_000), List.of())).isNotNull();
    assertThatThrownBy(() -> notification(" ", "b", null, List.of())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> notification("t".repeat(121), "b", null, List.of())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> notification("t", "b".repeat(4001), null, List.of())).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> notification("t", "b", "c".repeat(16_001), List.of())).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void notificationActionsAtMostFour() {
    List<NotificationAction> four = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      four.add(new NotificationAction("a" + i, "l", null));
    }
    assertThat(notification("t", "b", null, four)).isNotNull();
    four.add(new NotificationAction("a4", "l", null));
    assertThatThrownBy(() -> notification("t", "b", null, four)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void notificationExpiry() {
    assertThat(new Notification(ID1, NotificationPriority.HIGH, "t", "b", PrivacyClass.CLOUD_OK, null, List.of(), ID2, T0, T0.plusSeconds(1))).isNotNull();
    assertThatThrownBy(() -> new Notification(ID1, NotificationPriority.HIGH, "t", "b", PrivacyClass.CLOUD_OK, null, List.of(), null, T0, T0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Notification(ID1, NotificationPriority.HIGH, "t", "b", PrivacyClass.CLOUD_OK, null, List.of(), null, T0, T0.minusSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void notificationCopiesActionsAndRoundTrips() {
    var actions = new ArrayList<>(List.of(new NotificationAction("a", "l", null)));
    Notification n = notification("t", "b", "copy me", actions);
    actions.clear();
    assertThat(n.actions()).hasSize(1);
    assertThatThrownBy(() -> n.actions().clear()).isInstanceOf(UnsupportedOperationException.class);
    roundTrip(n);
    roundTrip(new Notification(ID1, NotificationPriority.CRITICAL, "t", "b", PrivacyClass.NEVER_LOG, null, List.of(), ID2, T0, T0.plus(Duration.ofHours(1))));
  }

  // ---- receipts and sessions

  @Test
  void deliveryReceipt() {
    roundTrip(new DeliveryReceipt("web", DeliveryStatus.DELIVERED, null, T0));
    roundTrip(new DeliveryReceipt("ntfy", DeliveryStatus.REDACTED_DELIVERED, "redacted", T0));
    assertThatThrownBy(() -> new DeliveryReceipt("Bad_Id", DeliveryStatus.DELIVERED, null, T0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DeliveryReceipt("a".repeat(33), DeliveryStatus.DELIVERED, null, T0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new DeliveryReceipt("web", null, null, T0)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void sessionRef() {
    SessionRef s = new SessionRef("sess-1", "web", ApproverFactor.WEBAUTHN_PASSKEY, T0, T0.plusSeconds(30));
    roundTrip(s);
    assertThatThrownBy(() -> new SessionRef(" ", "web", ApproverFactor.WEBAUTHN_PASSKEY, T0, T0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SessionRef("s", "", ApproverFactor.WEBAUTHN_PASSKEY, T0, T0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SessionRef("s".repeat(129), "web", ApproverFactor.WEBAUTHN_PASSKEY, T0, T0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SessionRef("s", "web", null, T0, T0)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SessionRef("s", "web", ApproverFactor.WEBAUTHN_PASSKEY, null, T0)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new SessionRef("s", "web", ApproverFactor.WEBAUTHN_PASSKEY, T0, null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void ingressReceipt() {
    roundTrip(new IngressReceipt(ID1, IngressStatus.ACCEPTED, null));
    roundTrip(new IngressReceipt(ID1, IngressStatus.REJECTED, "unknown session"));
    assertThatThrownBy(() -> new IngressReceipt(null, IngressStatus.ACCEPTED, null)).isInstanceOf(NullPointerException.class);
  }

  // ---- interfaces are implementable from contracts alone

  @Test
  void portsCompileAndBehaveAsDocumented() {
    NotificationPort np =
        new NotificationPort() {
          public String channelId() { return "telegram"; }
          public PrivacyClass privacyCeiling() { return PrivacyClass.CLOUD_OK; }
          public Set<SurfaceFeature> features() { return Set.of(SurfaceFeature.ACTIONS); }
          public DeliveryReceipt notify(Notification n) {
            DeliveryStatus st = n.privacy().atLeastAsStrictAs(PrivacyClass.LOCAL_ONLY) ? DeliveryStatus.REJECTED : DeliveryStatus.DELIVERED;
            return new DeliveryReceipt(channelId(), st, null, T0);
          }
        };
    assertThat(np.notify(notification("t", "b", null, List.of())).status()).isEqualTo(DeliveryStatus.REJECTED);

    ApprovalChannelPort ac =
        new ApprovalChannelPort() {
          public String channelId() { return "web"; }
          public Set<ApproverFactor> supportedFactors() { return Set.of(ApproverFactor.WEBAUTHN_PASSKEY); }
          public DeliveryReceipt present(ApprovalRequest r) { return new DeliveryReceipt("web", DeliveryStatus.DELIVERED, null, T0); }
          public void withdraw(in.buddyai.assistant.common.id.Ulid id, WithdrawReason reason) {}
        };
    assertThat(ac.supportedFactors()).containsExactly(ApproverFactor.WEBAUTHN_PASSKEY);
    assertThat(ApprovalChannelPort.WithdrawReason.values())
        .containsExactly(
            ApprovalChannelPort.WithdrawReason.DECIDED_ELSEWHERE, ApprovalChannelPort.WithdrawReason.EXPIRED,
            ApprovalChannelPort.WithdrawReason.SUPERSEDED, ApprovalChannelPort.WithdrawReason.CANCELLED);

    EventIngressPort ingress = (Event e, SessionRef s) -> new IngressReceipt(e.eventId(), IngressStatus.ACCEPTED, null);
    var msg = new UserMessage(ID1, T0, user(), "s", "web", "hi");
    var session = new SessionRef("s", "web", ApproverFactor.WEBAUTHN_PASSKEY, T0, T0);
    assertThat(ingress.submit(msg, session).status()).isEqualTo(IngressStatus.ACCEPTED);
  }

  @Test
  void enumsMatchSpec() {
    assertThat(NotificationPriority.values()).containsExactly(NotificationPriority.LOW, NotificationPriority.NORMAL, NotificationPriority.HIGH, NotificationPriority.CRITICAL);
    assertThat(DeliveryStatus.values()).hasSize(5);
    assertThat(SurfaceFeature.values()).hasSize(6);
    assertThat(IngressStatus.values()).hasSize(3);
  }
}
