package in.buddyai.assistant.core.audit.chain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.core.audit.spec.AuditGoldenFileTest;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** CP-P1-26: every golden header vector hashes as recorded; every header field is bound. */
class AuditHashGoldenTest {

  static AuditHeader parse(JsonNode h) {
    return new AuditHeader(
        h.get("seq").asLong(),
        Ulid.parse(h.get("eventId").asString()),
        h.get("eventType").asString(),
        h.get("recordedAt").asLong(),
        h.get("observedAt").asLong(),
        Ulid.parse(h.get("keyId").asString()),
        Sha256Digest.parse(h.get("payloadDigest").asString()),
        Sha256Digest.parse(h.get("prevHash").asString()));
  }

  static List<JsonNode> vectors() {
    List<JsonNode> out = new ArrayList<>();
    AuditGoldenFileTest.golden().get("headerVectors").forEach(out::add);
    return out;
  }

  @Test
  void allVectorsMatch() {
    assertThat(vectors()).hasSizeGreaterThanOrEqualTo(3);
    for (JsonNode v : vectors()) {
      AuditHeader header = parse(v.get("input"));
      assertThat(AuditRecordHasher.canonicalJson(header).value())
          .as(v.get("name").asString())
          .isEqualTo(v.get("canonical").asString());
      assertThat(AuditRecordHasher.hash(header).toString())
          .as(v.get("name").asString())
          .isEqualTo(v.get("hash").asString());
    }
  }

  @Test
  void chainLinksInVectorsAreConsistent() {
    List<JsonNode> vs = vectors();
    for (int i = 1; i < vs.size(); i++) {
      assertThat(vs.get(i).get("input").get("prevHash").asString())
          .isEqualTo(vs.get(i - 1).get("hash").asString());
    }
  }

  @Test
  void changingAnyHeaderFieldOneAtATimeChangesTheHash() {
    AuditHeader base = parse(vectors().get(1).get("input"));
    Sha256Digest baseHash = AuditRecordHasher.hash(base);
    Ulid other = Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0Z9Z");
    Sha256Digest otherDigest = Sha256Digest.parse("sha256:" + "ab".repeat(32));
    List<UnaryOperator<AuditHeader>> mutations =
        List.of(
            h -> new AuditHeader(h.seq() + 1, h.eventId(), h.eventType(), h.recordedAt(), h.observedAt(), h.keyId(), h.payloadDigest(), h.prevHash()),
            h -> new AuditHeader(h.seq(), other, h.eventType(), h.recordedAt(), h.observedAt(), h.keyId(), h.payloadDigest(), h.prevHash()),
            h -> new AuditHeader(h.seq(), h.eventId(), "approval.denied", h.recordedAt(), h.observedAt(), h.keyId(), h.payloadDigest(), h.prevHash()),
            h -> new AuditHeader(h.seq(), h.eventId(), h.eventType(), h.recordedAt() + 1, h.observedAt(), h.keyId(), h.payloadDigest(), h.prevHash()),
            h -> new AuditHeader(h.seq(), h.eventId(), h.eventType(), h.recordedAt(), h.observedAt() + 1, h.keyId(), h.payloadDigest(), h.prevHash()),
            h -> new AuditHeader(h.seq(), h.eventId(), h.eventType(), h.recordedAt(), h.observedAt(), other, h.payloadDigest(), h.prevHash()),
            h -> new AuditHeader(h.seq(), h.eventId(), h.eventType(), h.recordedAt(), h.observedAt(), h.keyId(), otherDigest, h.prevHash()),
            h -> new AuditHeader(h.seq(), h.eventId(), h.eventType(), h.recordedAt(), h.observedAt(), h.keyId(), h.payloadDigest(), otherDigest));
    assertThat(mutations).hasSize(8);
    List<Sha256Digest> seen = new ArrayList<>(List.of(baseHash));
    for (UnaryOperator<AuditHeader> m : mutations) {
      Sha256Digest changed = AuditRecordHasher.hash(m.apply(base));
      assertThat(seen).doesNotContain(changed);
      seen.add(changed);
    }
  }

  @Test
  void genesisRule() {
    AuditHeader genesis = parse(vectors().get(0).get("input"));
    assertThat(genesis.prevHash()).isEqualTo(AuditRecordHasher.GENESIS_PREV_HASH);
    assertThat(AuditRecordHasher.GENESIS_PREV_HASH.toString()).isEqualTo("sha256:" + "0".repeat(64));
    assertThatThrownBy(
            () -> new AuditHeader(1, genesis.eventId(), genesis.eventType(), 1, 1, genesis.keyId(), genesis.payloadDigest(), genesis.payloadDigest()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new AuditHeader(2, genesis.eventId(), genesis.eventType(), 1, 1, genesis.keyId(), genesis.payloadDigest(), AuditRecordHasher.GENESIS_PREV_HASH))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new AuditHeader(0, genesis.eventId(), genesis.eventType(), 1, 1, genesis.keyId(), genesis.payloadDigest(), AuditRecordHasher.GENESIS_PREV_HASH))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void headerHasExactlyTheNineAdr007Members() {
    AuditHeader h = parse(vectors().get(0).get("input"));
    assertThat(AuditRecordHasher.canonicalJson(h).toTree().propertyNames())
        .containsExactlyInAnyOrder(
            "v", "seq", "eventId", "eventType", "recordedAt", "observedAt", "keyId", "payloadDigest", "prevHash");
  }

  @Test
  void eventTypeMustFollowTheCodeGrammar() {
    AuditHeader h = parse(vectors().get(0).get("input"));
    for (String bad : new String[] {"Memory.fact", "memory..fact", "memory.", ".memory", "memory fact", "1memory.fact", "memory.Fact", ""}) {
      assertThatThrownBy(() -> new AuditHeader(h.seq(), h.eventId(), bad, 1, 1, h.keyId(), h.payloadDigest(), h.prevHash()))
          .as(bad)
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThat(new AuditHeader(h.seq(), h.eventId(), "approval.hash_mismatch", 1, 1, h.keyId(), h.payloadDigest(), h.prevHash()))
        .isNotNull();
    assertThat(new AuditHeader(h.seq(), h.eventId(), "subject.forgotten", 1, 1, h.keyId(), h.payloadDigest(), h.prevHash()))
        .isNotNull();
  }

  @Test
  void uppercaseHexDigestsAreRejected() {
    assertThatThrownBy(() -> Sha256Digest.parse("sha256:" + "AB".repeat(32)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void systemKeyIdIsNotAKeyIdOfAnOwnerWrapVector() {
    JsonNode g = AuditGoldenFileTest.golden();
    List<String> ownerKeys = new ArrayList<>();
    g.get("kekWrapAadVectors").forEach(v -> {
      if (v.get("input").get("subjectId").asString().equals("owner")) {
        ownerKeys.add(v.get("input").get("keyId").asString());
      }
    });
    for (JsonNode v : vectors()) {
      if (v.get("input").get("eventType").asString().equals("subject.forgotten")) {
        assertThat(ownerKeys).doesNotContain(v.get("input").get("keyId").asString());
      }
    }
  }
}
