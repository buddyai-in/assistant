package in.buddyai.assistant.core.audit.spec;

import static org.assertj.core.api.Assertions.assertThat;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.Jcs;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** CP-P1-24: every vector in audit-golden.json parses and is already in JCS form. */
public class AuditGoldenFileTest {

  static final List<String> GROUPS =
      List.of(
          "headerVectors",
          "aadVectors",
          "kekWrapAadVectors",
          "anchorStatementVectors",
          "incidentLineVectors",
          "redactionVectors",
          "payloadVectors");

  public static JsonNode golden() {
    try (InputStream in =
        AuditGoldenFileTest.class.getResourceAsStream("/golden/audit-golden.json")) {
      assertThat(in).as("audit-golden.json on the test classpath").isNotNull();
      return BuddyJson.mapper().readTree(new String(in.readAllBytes(), StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  void everyGroupIsPresentAndNonEmpty() {
    JsonNode root = golden();
    assertThat(root.get("v").asInt()).isEqualTo(1);
    for (String g : GROUPS) {
      assertThat(root.get(g)).as(g).isNotNull();
      assertThat(root.get(g).isArray()).as(g).isTrue();
      assertThat(root.get(g).size()).as(g).isGreaterThan(0);
    }
  }

  @Test
  void everyCanonicalStringIsAlreadyJcsAndEqualsItsInput() {
    JsonNode root = golden();
    List<String> checked = new ArrayList<>();
    for (String g : GROUPS) {
      for (JsonNode vec : root.get(g)) {
        String name = g + "/" + vec.get("name").asString();
        String canonical = vec.get("canonical").asString();
        assertThat(Jcs.canonicalize(canonical)).as(name + " canonical is JCS").isEqualTo(canonical);
        assertThat(Jcs.canonicalize(vec.get("input")))
            .as(name + " input -> canonical")
            .isEqualTo(canonical);
        checked.add(name);
      }
    }
    assertThat(checked).hasSizeGreaterThanOrEqualTo(GROUPS.size());
  }

  @Test
  void incidentAndClosedLinesHaveTheirExactShapes() {
    java.util.Set<String> incident = java.util.Set.of("v", "incidentId", "detectedAt", "kind", "firstBadSeq", "detail");
    java.util.Set<String> closed = java.util.Set.of("v", "incidentId", "kind", "closedAt", "ackSeq");
    int closedCount = 0;
    for (JsonNode vec : golden().get("incidentLineVectors")) {
      JsonNode in = vec.get("input");
      java.util.Set<String> names = new java.util.HashSet<>();
      in.propertyNames().forEach(names::add);
      if (in.get("kind").asString().equals("CLOSED")) {
        closedCount++;
        assertThat(names).isEqualTo(closed);
        assertThat(in.get("closedAt").isIntegralNumber()).isTrue();
        assertThat(in.get("ackSeq").isIntegralNumber()).isTrue();
      } else {
        assertThat(names).isSubsetOf(incident).contains("v", "incidentId", "detectedAt", "kind", "detail");
        assertThat(names).doesNotContain("closedAt", "ackSeq");
      }
    }
    assertThat(closedCount).isEqualTo(1);
  }

  @Test
  void everyHexInTheGoldenFileIsLowercase() {
    String all = golden().toString();
    java.util.regex.Matcher m = java.util.regex.Pattern.compile("(sha256|hmac-sha256):([0-9a-zA-Z]+)").matcher(all);
    int n = 0;
    while (m.find()) {
      assertThat(m.group(2)).matches("[0-9a-f]{64}");
      n++;
    }
    assertThat(n).isGreaterThan(5);
  }
}
