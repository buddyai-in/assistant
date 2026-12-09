package in.buddyai.assistant.connector.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.contracts.capability.CapabilityId;
import in.buddyai.assistant.contracts.event.Event;
import in.buddyai.assistant.contracts.plugin.PluginManifest;
import in.buddyai.assistant.contracts.tool.ToolName;
import in.buddyai.assistant.contracts.trust.PrivacyClass;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** connector-spi-spec section 5: shape and invariants of the Java SPI. */
class SpiTypesTest {

  private static final CanonicalJson ARGS = CanonicalJson.of("{\"to\":\"x\"}");
  private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");

  private static Invocation invocation(String key) {
    return new Invocation(
        new ToolName("messenger.example", "send_message"), CapabilityId.MESSAGING_SEND, ARGS, key, null, NOW.plusSeconds(30));
  }

  @Test
  void invocationRequiresAllFieldsExceptTheApprovalId() {
    Invocation i = invocation("k-1");
    assertThat(i.approvalId()).isNull();
    assertThat(new Invocation(i.toolName(), i.capability(), i.args(), "k-2", Ulid.parse("01ARZ3NDEKTSV4RRFFQ69G5FAV"), i.deadline()).approvalId())
        .isNotNull();
    assertThatNullPointerException().isThrownBy(() -> new Invocation(null, i.capability(), ARGS, "k", null, NOW));
    assertThatNullPointerException().isThrownBy(() -> new Invocation(i.toolName(), null, ARGS, "k", null, NOW));
    assertThatNullPointerException().isThrownBy(() -> new Invocation(i.toolName(), i.capability(), null, "k", null, NOW));
    assertThatNullPointerException().isThrownBy(() -> new Invocation(i.toolName(), i.capability(), ARGS, null, null, NOW));
    assertThatNullPointerException().isThrownBy(() -> new Invocation(i.toolName(), i.capability(), ARGS, "k", null, null));
  }

  @Test
  void invocationRejectsABlankIdempotencyKey() {
    assertThatThrownBy(() -> invocation(" ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> invocation("")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void succeededCarriesOutputAndPrivacy() {
    var ok = new InvocationOutcome.Succeeded(CanonicalJson.of("{\"id\":1}"), PrivacyClass.LOCAL_ONLY);
    assertThat(ok.privacy()).isEqualTo(PrivacyClass.LOCAL_ONLY);
    assertThatNullPointerException().isThrownBy(() -> new InvocationOutcome.Succeeded(null, PrivacyClass.LOCAL_ONLY));
    assertThatNullPointerException().isThrownBy(() -> new InvocationOutcome.Succeeded(ARGS, null));
  }

  @ParameterizedTest
  @ValueSource(strings = {"A", "a_b", "1ABC", "ABC-DEF", "ABC DEF", "", " "})
  void everyFailureOutcomeRejectsACodeOutsideTheSpecifiedPattern(String code) {
    assertThatThrownBy(() -> new InvocationOutcome.Unavailable(code, "m")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InvocationOutcome.Unsupported(code, "m")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InvocationOutcome.Failed(code, "m")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new InvocationOutcome.Ambiguous(code, "m")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void codePatternBoundaryIs2To64Characters() {
    String max = "A" + "B".repeat(63);
    assertThat(new InvocationOutcome.Failed(max, "m").code()).hasSize(64);
    assertThatThrownBy(() -> new InvocationOutcome.Failed(max + "C", "m")).isInstanceOf(IllegalArgumentException.class);
    assertThat(new InvocationOutcome.Failed("AB", "m").code()).isEqualTo("AB");
    assertThatThrownBy(() -> new InvocationOutcome.Failed("A", "m")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void failureOutcomesRequireAMessage() {
    assertThatNullPointerException().isThrownBy(() -> new InvocationOutcome.Ambiguous("TIMEOUT_AFTER_SEND", null));
  }

  @Test
  void outcomeHierarchyIsSealedAndExhaustivelySwitchable() {
    InvocationOutcome o = new InvocationOutcome.Ambiguous("TIMEOUT_AFTER_SEND", "request sent, no reply");
    String kind =
        switch (o) {
          case InvocationOutcome.Succeeded s -> "ok";
          case InvocationOutcome.Unavailable u -> "unavailable";
          case InvocationOutcome.Unsupported u -> "unsupported";
          case InvocationOutcome.Failed f -> "failed";
          case InvocationOutcome.Ambiguous a -> "ambiguous";
        };
    assertThat(kind).isEqualTo("ambiguous");
    assertThat(InvocationOutcome.class.isSealed()).isTrue();
    assertThat(InvocationOutcome.class.getPermittedSubclasses()).hasSize(5);
  }

  @Test
  void healthStatusHasThreeStatesAndRequiresStateAndTime() {
    assertThat(HealthStatus.State.values())
        .containsExactly(HealthStatus.State.HEALTHY, HealthStatus.State.DEGRADED, HealthStatus.State.UNHEALTHY);
    assertThat(new HealthStatus(HealthStatus.State.HEALTHY, null, NOW).detail()).isNull();
    assertThatNullPointerException().isThrownBy(() -> new HealthStatus(null, null, NOW));
    assertThatNullPointerException().isThrownBy(() -> new HealthStatus(HealthStatus.State.HEALTHY, null, null));
  }

  @Test
  void connectorExceptionCarriesACode() {
    var e = new ConnectorException("CONFIG_INVALID", "missing region");
    assertThat(e.code()).isEqualTo("CONFIG_INVALID");
    assertThat(e).hasMessage("missing region").isInstanceOf(Exception.class);
    assertThatNullPointerException().isThrownBy(() -> new ConnectorException(null, "m"));
  }

  @Test
  void aConnectorCanBeImplementedAgainstContractsAndCommonOnly() throws Exception {
    AtomicBoolean closed = new AtomicBoolean();
    PluginManifest manifest = ManifestFixtures.parse(ManifestFixtures.read(ManifestFixtures.manifests("valid").getFirst()));
    Connector c =
        new Connector() {
          @Override
          public PluginManifest manifest() {
            return manifest;
          }

          @Override
          public void start(ConnectorContext context) throws ConnectorException {
            context.events();
            context.secrets();
            context.clock();
            context.logger();
            context.config();
          }

          @Override
          public HealthStatus health() {
            return new HealthStatus(HealthStatus.State.HEALTHY, null, NOW);
          }

          @Override
          public InvocationOutcome invoke(Invocation invocation) {
            return new InvocationOutcome.Succeeded(ARGS, PrivacyClass.LOCAL_ONLY);
          }

          @Override
          public void close() {
            closed.set(true);
          }
        };
    try (Connector auto = c) {
      assertThat(auto.invoke(invocation("k"))).isInstanceOf(InvocationOutcome.Succeeded.class);
      assertThat(auto.manifest()).isSameAs(manifest);
    }
    assertThat(closed).isTrue();
  }

  @Test
  void secretLeaseIsAutoCloseableAndExposesACharArray() {
    char[] secret = {'s', '3', 'c'};
    SecretLease lease =
        new SecretLease() {
          @Override
          public char[] value() {
            return secret;
          }

          @Override
          public Instant expiresAt() {
            return NOW;
          }

          @Override
          public void close() {
            java.util.Arrays.fill(secret, '\0');
          }
        };
    SecretAccess access = (name, ttl) -> lease;
    try (SecretLease l = leaseOf(access)) {
      assertThat(l.value()).containsExactly('s', '3', 'c');
    }
    assertThat(secret).containsOnly('\0');
  }

  private static SecretLease leaseOf(SecretAccess access) {
    try {
      return access.lease("api_key", Duration.ofMinutes(1));
    } catch (ConnectorException e) {
      throw new AssertionError(e);
    }
  }

  @Test
  void inboundEventSinkAcceptsContractsEvents() {
    List<Event> seen = new java.util.ArrayList<>();
    InboundEventSink sink = seen::add;
    assertThat(sink).isNotNull();
    InstantSource clock = InstantSource.fixed(NOW);
    assertThat(clock.instant()).isEqualTo(NOW);
  }
}
