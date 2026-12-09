package in.buddyai.assistant.contracts.tool;

import static in.buddyai.assistant.contracts.Fixtures.ID1;
import static in.buddyai.assistant.contracts.Fixtures.ID2;
import static in.buddyai.assistant.contracts.Fixtures.T0;
import static in.buddyai.assistant.contracts.Fixtures.external;
import static in.buddyai.assistant.contracts.Fixtures.roundTrip;
import static in.buddyai.assistant.contracts.Fixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.trust.Taint;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ToolTypesTest {
  private static final CanonicalJson OBJ = CanonicalJson.of("{\"a\":1}");
  private static final ToolName TOOL = new ToolName("buddyai-connector-email", "send_message");

  private static ToolCallProposal proposal(CapabilityId cap, CanonicalJson args, String rationale, String key) {
    return new ToolCallProposal(ID1, ID2, TOOL, cap, args, Taint.of(user()), rationale, key, T0);
  }

  @Test
  void toolNameParseToStringAndJson() {
    ToolName n = ToolName.parse("buddyai-connector-email/send_message");
    assertThat(n).isEqualTo(TOOL);
    assertThat(n.toString()).isEqualTo("buddyai-connector-email/send_message");
    assertThat(BuddyJson.mapper().writeValueAsString(n)).isEqualTo("\"buddyai-connector-email/send_message\"");
    assertThat(roundTrip(n)).isEqualTo("\"buddyai-connector-email/send_message\"");
  }

  @Test
  void toolNameRejectsBadParts() {
    for (String bad : new String[] {"nosep", "/tool", "plugin/", "Plugin/tool", "plug in/tool", "p/t o", "-p/t"}) {
      assertThatThrownBy(() -> ToolName.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new ToolName("a".repeat(65), "t")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolName("a", "t".repeat(65))).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ToolName.parse("a/b/c")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolName(null, "t")).isInstanceOf(NullPointerException.class);
  }

  @Test
  void toolSchemaInvariants() {
    ToolSchema s = new ToolSchema("send", "Sends", OBJ, null);
    roundTrip(s);
    roundTrip(new ToolSchema("send", "Sends", OBJ, OBJ));
    assertThatThrownBy(() -> new ToolSchema("bad name", "d", OBJ, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolSchema("n", " ", OBJ, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolSchema("n", "d".repeat(4097), OBJ, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolSchema("n", "d", CanonicalJson.of("[]"), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolSchema("n", "d", OBJ, CanonicalJson.of("1")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolSchema("n", "d", null, null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void proposalValidAndRoundTrip() {
    ToolCallProposal p = proposal(CapabilityId.MESSAGING_SEND, OBJ, "because", "key-1:a.b_c");
    roundTrip(p);
    roundTrip(proposal(CapabilityId.MESSAGING_SEND, OBJ, "", "k"));
  }

  @Test
  void proposalHasNoTierField() {
    assertThat(Arrays.stream(ToolCallProposal.class.getRecordComponents()).map(RecordComponent::getName))
        .noneMatch(n -> n.toLowerCase().contains("tier"));
  }

  @Test
  void proposalInvariants() {
    assertThatThrownBy(() -> proposal(CapabilityId.MESSAGING_SEND, CanonicalJson.of("[1]"), "", "k"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> proposal(CapabilityId.APPROVE_STRONG, OBJ, "", "k"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("SYSTEM");
    assertThatThrownBy(() -> proposal(CapabilityId.MESSAGING_SEND, OBJ, "r".repeat(2001), "k"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(proposal(CapabilityId.MESSAGING_SEND, OBJ, "r".repeat(2000), "k")).isNotNull();
    for (String badKey : new String[] {"", "has space", "k".repeat(129), "bad/slash"}) {
      assertThatThrownBy(() -> proposal(CapabilityId.MESSAGING_SEND, OBJ, "", badKey))
          .as(badKey)
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(proposal(CapabilityId.MESSAGING_SEND, OBJ, "", "k".repeat(128))).isNotNull();
  }

  @Test
  void proposalArgsSizeLimit() {
    // {"a":"xxx"} overhead is 8 bytes
    String atLimit = "{\"a\":\"" + "x".repeat(256 * 1024 - 8) + "\"}";
    assertThat(proposal(CapabilityId.MESSAGING_SEND, CanonicalJson.of(atLimit), "", "k")).isNotNull();
    String over = "{\"a\":\"" + "x".repeat(256 * 1024 - 7) + "\"}";
    assertThatThrownBy(() -> proposal(CapabilityId.MESSAGING_SEND, CanonicalJson.of(over), "", "k"))
        .isInstanceOf(IllegalArgumentException.class);
    // multi-byte characters count in UTF-8 bytes, not chars
    String multi = "{\"a\":\"" + "€".repeat(90_000) + "\"}";
    assertThatThrownBy(() -> proposal(CapabilityId.MESSAGING_SEND, CanonicalJson.of(multi), "", "k"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void statusSideEffectExcluded() {
    Set<ToolCallStatus> excluded =
        EnumSet.of(
            ToolCallStatus.UNAVAILABLE,
            ToolCallStatus.UNSUPPORTED,
            ToolCallStatus.DENIED_BY_POLICY,
            ToolCallStatus.APPROVAL_REQUIRED,
            ToolCallStatus.APPROVAL_EXPIRED);
    for (ToolCallStatus s : ToolCallStatus.values()) {
      assertThat(s.sideEffectExcluded()).as(s.name()).isEqualTo(excluded.contains(s));
    }
  }

  @Test
  void resultSuccessAndFailureShapes() {
    ToolCallResult ok = new ToolCallResult(ID1, ToolCallStatus.SUCCEEDED, OBJ, external(), null, null, T0);
    roundTrip(ok);
    ToolCallResult failed = new ToolCallResult(ID1, ToolCallStatus.FAILED, null, null, "SMTP_DOWN", "msg", T0);
    roundTrip(failed);

    assertThatThrownBy(() -> new ToolCallResult(ID1, ToolCallStatus.SUCCEEDED, null, external(), null, null, T0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolCallResult(ID1, ToolCallStatus.SUCCEEDED, OBJ, null, null, null, T0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolCallResult(ID1, ToolCallStatus.SUCCEEDED, OBJ, external(), "X_ERR", null, T0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolCallResult(ID1, ToolCallStatus.SUCCEEDED, OBJ, external(), null, "m", T0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ToolCallResult(ID1, ToolCallStatus.FAILED, null, null, null, null, T0))
        .isInstanceOf(IllegalArgumentException.class);
    for (String badCode : new String[] {"lower", "A", "1ABC", "A".repeat(65), "HAS-DASH"}) {
      assertThatThrownBy(() -> new ToolCallResult(ID1, ToolCallStatus.FAILED, null, null, badCode, null, T0))
          .as(badCode)
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(
            () -> new ToolCallResult(ID1, ToolCallStatus.FAILED, null, null, "OK_CODE", "m".repeat(1001), T0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new ToolCallResult(ID1, ToolCallStatus.FAILED, null, null, "OK_CODE", "m".repeat(1000), T0))
        .isNotNull();
  }
}
