package in.buddyai.assistant.core.audit.chain;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.common.id.Ulid;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IncidentLogTest {

  private final InstantSource clock = InstantSource.fixed(Instant.parse("2026-12-10T10:00:00Z"));

  private IncidentLog log(Path f) {
    return new IncidentLog(f, clock, new SecureRandom());
  }

  @Test
  void createsFileAndParentDirectories(@TempDir Path dir) throws Exception {
    Path f = dir.resolve("integrity").resolve("incidents.jsonl");
    Ulid id = log(f).append("HASH_MISMATCH", 3L, "d");
    List<String> lines = Files.readAllLines(f);
    assertThat(lines).hasSize(1);
    assertThat(lines.get(0)).contains("\"incidentId\":\"" + id.value() + "\"").contains("\"firstBadSeq\":3");
  }

  @Test
  void appendsInOrderOneLineEach(@TempDir Path dir) throws Exception {
    Path f = dir.resolve("i.jsonl");
    IncidentLog l = log(f);
    Ulid a = l.append("SEQ_GAP", 2L, "a");
    Ulid b = l.append("LINK_BREAK", null, "b");
    List<String> lines = Files.readAllLines(f);
    assertThat(lines).hasSize(2);
    assertThat(lines.get(0)).contains(a.value()).contains("SEQ_GAP");
    assertThat(lines.get(1)).contains(b.value()).contains("LINK_BREAK").doesNotContain("firstBadSeq");
  }

  @Test
  void tornLineIsTerminatedSoTheNewIncidentKeepsItsOwnLine(@TempDir Path dir) throws Exception {
    Path f = dir.resolve("i.jsonl");
    Files.write(f, "{\"v\":1,\"incidentId\":\"01HZX".getBytes(StandardCharsets.UTF_8));
    Ulid id = log(f).append("HASH_MISMATCH", 7L, "d");
    List<String> lines = Files.readAllLines(f);
    assertThat(lines).hasSize(2);
    assertThat(lines.get(0)).isEqualTo("{\"v\":1,\"incidentId\":\"01HZX");
    assertThat(lines.get(1)).startsWith("{").contains("\"incidentId\":\"" + id.value() + "\"");
  }

  @Test
  void cleanFileGetsNoExtraBlankLine(@TempDir Path dir) throws Exception {
    Path f = dir.resolve("i.jsonl");
    IncidentLog l = log(f);
    l.append("A", null, "x");
    l.append("B", null, "y");
    assertThat(Files.readString(f)).doesNotContain("\n\n");
  }
}
