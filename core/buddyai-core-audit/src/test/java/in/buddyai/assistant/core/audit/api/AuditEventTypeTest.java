package in.buddyai.assistant.core.audit.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class AuditEventTypeTest {
  @Test
  void codesMatchAuditSpecSection3() {
    List<String> codes = Arrays.stream(AuditEventType.values()).map(AuditEventType::code).toList();
    assertThat(codes)
        .containsExactlyInAnyOrder(
            "memory.fact.written", "memory.fact.proposed", "memory.fact.promoted", "memory.fact.rejected",
            "approval.created", "approval.granted", "approval.denied", "approval.withdrawn",
            "approval.consumed", "approval.expired", "standing_approval.used",
            "standing_approval.revoked", "standing_approval.invalidated", "subject.forget_requested",
            "subject.forgotten", "integrity.lockdown", "integrity.acknowledged");
  }

  @Test
  void subjectRefIds() {
    assertThat(SubjectRef.owner().id()).isEqualTo("owner");
    assertThat(SubjectRef.system().id()).isEqualTo("system");
  }
}
