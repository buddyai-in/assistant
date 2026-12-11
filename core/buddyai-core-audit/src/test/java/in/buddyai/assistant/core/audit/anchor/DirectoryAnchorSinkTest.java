package in.buddyai.assistant.core.audit.anchor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import in.buddyai.assistant.core.audit.spi.AnchorSinkUnavailableException;
import in.buddyai.assistant.core.audit.spi.MalformedAnchorException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DirectoryAnchorSinkTest {

  private static final Ulid ID = Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0J6J");

  @TempDir Path root;
  Path dir; // the namespace directory of ID

  @org.junit.jupiter.api.BeforeEach
  void namespace() throws Exception {
    DirectoryAnchorSink.provision(root, ID);
    dir = root.resolve(ID.value());
  }

  private static SignedAnchor anchor(long seq, int sigByte) {
    AnchorStatement s =
        new AnchorStatement(
            Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0J6J"),
            seq,
            Sha256Digest.parse("sha256:" + "ab".repeat(32)),
            1_796_774_530_000L + seq,
            Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0K7M"));
    byte[] sig = new byte[64];
    Arrays.fill(sig, (byte) sigByte);
    return new SignedAnchor(s.bytes(), sig);
  }

  private List<String> names() throws Exception {
    try (Stream<Path> s = Files.list(dir)) {
      return s.map(p -> p.getFileName().toString()).sorted().toList();
    }
  }

  @Test
  void emptyDirectoryHasNoLatest() {
    assertThat(new DirectoryAnchorSink(root, ID).latest()).isEmpty();
  }

  @Test
  void publishWritesOneLowercaseHexFilePerAnchorAndLeavesNoTempFiles() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    sink.publish(anchor(3, 0xAB));
    assertThat(names()).containsExactly("anchor-00000000000000000003.json");
    String text = Files.readString(dir.resolve("anchor-00000000000000000003.json"));
    assertThat(text).contains("\"signature\":\"" + "ab".repeat(64) + "\"");
    assertThat(sink.latest()).contains(anchor(3, 0xAB));
  }

  @Test
  void latestIsTheHighestSeqNotTheNewestFile() {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    sink.publish(anchor(10, 1));
    sink.publish(anchor(2, 2));
    sink.publish(anchor(100, 3));
    sink.publish(anchor(9, 4));
    assertThat(sink.latest().orElseThrow().parsed().seq()).isEqualTo(100);
  }

  @Test
  void anExistingAnchorIsNeverOverwritten() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    sink.publish(anchor(5, 1));
    Path file = dir.resolve("anchor-00000000000000000005.json");
    String before = Files.readString(file);
    assertThatThrownBy(() -> sink.publish(anchor(5, 2))).isInstanceOf(IllegalStateException.class);
    assertThat(Files.readString(file)).isEqualTo(before);
    assertThat(names()).hasSize(1);
  }

  @Test
  void republishingTheIdenticalAnchorIsAllowed() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    sink.publish(anchor(5, 1));
    sink.publish(anchor(5, 1));
    assertThat(names()).hasSize(1);
  }

  @Test
  void filesWhoseNamesDoNotMatchArePlainlyIgnored() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    sink.publish(anchor(4, 1));
    Files.writeString(dir.resolve(".tmp-leftover"), "{}");
    Files.writeString(dir.resolve("anchor-9.json"), "garbage");
    Files.writeString(dir.resolve("notes.txt"), "garbage");
    assertThat(sink.latest().orElseThrow().parsed().seq()).isEqualTo(4);
  }

  private void expectMalformedNewest(String content) throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    sink.publish(anchor(4, 1));
    Files.writeString(dir.resolve("anchor-00000000000000000009.json"), content);
    assertThatThrownBy(sink::latest)
        .isInstanceOf(MalformedAnchorException.class)
        .isNotInstanceOf(AnchorSinkUnavailableException.class);
  }

  @Test
  void aNewestFileThatIsNotJsonIsMalformedNeverSkipped() throws Exception {
    expectMalformedNewest("garbage");
  }

  @Test
  void aNewestFileWithMissingFieldsIsMalformed() throws Exception {
    expectMalformedNewest("{\"signature\":\"ab\"}");
    Files.delete(dir.resolve("anchor-00000000000000000009.json"));
    expectMalformedNewest("{\"statement\":\"x\"}");
  }

  @Test
  void aNewestFileWithBadHexIsMalformed() throws Exception {
    String stmt = new String(anchor(9, 1).statement(), java.nio.charset.StandardCharsets.UTF_8);
    String json =
        BuddyJsonText.object("signature", "zz-not-hex", "statement", stmt);
    expectMalformedNewest(json);
  }

  @Test
  void aNewestFileWhoseNameAndSeqDisagreeIsMalformed() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    sink.publish(anchor(4, 1));
    Files.copy(
        dir.resolve(DirectoryAnchorSink.fileName(4)),
        dir.resolve(DirectoryAnchorSink.fileName(9)));
    assertThatThrownBy(sink::latest).isInstanceOf(MalformedAnchorException.class);
  }

  @Test
  void anIoErrorReadingTheNewestFileIsInconclusiveNotMalformedAndNotASkip() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    sink.publish(anchor(4, 1));
    Files.createDirectory(dir.resolve("anchor-00000000000000000009.json")); // read -> IOException
    assertThatThrownBy(sink::latest)
        .isInstanceOf(IllegalStateException.class)
        .isNotInstanceOf(MalformedAnchorException.class)
        .isNotInstanceOf(AnchorSinkUnavailableException.class);
  }

  @Test
  void aBrokenOlderFileDoesNotMatterWhileTheNewestIsGood() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    sink.publish(anchor(9, 1));
    Files.writeString(dir.resolve("anchor-00000000000000000004.json"), "garbage");
    assertThat(sink.latest().orElseThrow().parsed().seq()).isEqualTo(9);
  }

  @Test
  void aBareEmptyRootIsUnavailableForLatestAndPublishAndPublishCreatesNothing() throws Exception {
    Path bare = Files.createDirectory(root.resolve("mountpoint"));
    DirectoryAnchorSink sink = new DirectoryAnchorSink(bare, ID);
    assertThatThrownBy(sink::latest).isInstanceOf(AnchorSinkUnavailableException.class);
    assertThatThrownBy(() -> sink.publish(anchor(1, 1)))
        .isInstanceOf(AnchorSinkUnavailableException.class);
    try (Stream<Path> s = Files.list(bare)) {
      assertThat(s.count()).isZero();
    }
  }

  @Test
  void provisionRequiresAnExistingRootAndIsIdempotent() throws Exception {
    Path missing = root.resolve("nope");
    assertThatThrownBy(() -> DirectoryAnchorSink.provision(missing, ID))
        .isInstanceOf(AnchorSinkUnavailableException.class);
    assertThat(Files.exists(missing)).isFalse();
    DirectoryAnchorSink.provision(root, ID); // already provisioned in setUp
    assertThat(new DirectoryAnchorSink(root, ID).latest()).isEmpty();
  }

  @Test
  void aMissingRootIsUnavailableNotEmptyAndIsNeverCreated() {
    Path missing = root.resolve("unmounted").resolve("anchors");
    DirectoryAnchorSink sink = new DirectoryAnchorSink(missing, ID);
    assertThatThrownBy(() -> sink.publish(anchor(1, 1)))
        .isInstanceOf(AnchorSinkUnavailableException.class);
    assertThatThrownBy(sink::latest).isInstanceOf(AnchorSinkUnavailableException.class);
    assertThat(Files.exists(root.resolve("unmounted"))).isFalse();
  }

  @Test
  void aRootThatIsAFileIsUnavailable() throws Exception {
    Path file = Files.writeString(root.resolve("not-a-dir"), "x");
    DirectoryAnchorSink sink = new DirectoryAnchorSink(file, ID);
    assertThatThrownBy(sink::latest).isInstanceOf(AnchorSinkUnavailableException.class);
    assertThatThrownBy(() -> sink.publish(anchor(1, 1)))
        .isInstanceOf(AnchorSinkUnavailableException.class);
  }

  @Test
  void provisioningCreatesOnlyTheNamespaceAndThenLatestIsEmpty() throws Exception {
    Path fresh = Files.createDirectory(root.resolve("fresh"));
    DirectoryAnchorSink sink = new DirectoryAnchorSink(fresh, ID);
    DirectoryAnchorSink.provision(fresh, ID);
    assertThat(Files.list(fresh).map(p -> p.getFileName().toString()).toList())
        .containsExactly(ID.value());
    assertThat(sink.latest()).isEmpty();
    sink.publish(anchor(1, 1));
    assertThat(sink.latest()).contains(anchor(1, 1));
  }

  @Test
  void twoInstallsInOneRootNeverShareAnchors() throws Exception {
    Ulid other = Ulid.parse("01J9ZK3Q8M5W2R7T4V6X8Y0K7M");
    DirectoryAnchorSink.provision(root, other);
    DirectoryAnchorSink a = new DirectoryAnchorSink(root, ID);
    DirectoryAnchorSink b = new DirectoryAnchorSink(root, other);
    assertThat(b.latest()).isEmpty();
    a.publish(anchor(5, 1));
    assertThat(b.latest()).isEmpty();
    b.publish(anchor(5, 2)); // same seq, different install: no clash
    assertThat(a.latest()).contains(anchor(5, 1));
    assertThat(b.latest()).contains(anchor(5, 2));
  }

  @Test
  void aPreExistingFileAtTheTargetIsNeverReplaced() throws Exception {
    Path file = dir.resolve("anchor-00000000000000000006.json");
    Files.writeString(file, "someone else's file");
    DirectoryAnchorSink sink = new DirectoryAnchorSink(root, ID);
    assertThatThrownBy(() -> sink.publish(anchor(6, 1))).isInstanceOf(IllegalStateException.class);
    assertThat(Files.readString(file)).isEqualTo("someone else's file");
    assertThat(names()).containsExactly("anchor-00000000000000000006.json");
  }

  /** Tiny helper so the test does not depend on the production renderer. */
  private static final class BuddyJsonText {
    static String object(String k1, String v1, String k2, String v2) {
      return "{\"" + k1 + "\":" + quote(v1) + ",\"" + k2 + "\":" + quote(v2) + "}";
    }

    static String quote(String v) {
      return "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
  }

  private static byte[] bytesOf(Path p) throws Exception {
    return Files.readAllBytes(p);
  }

  @Test
  void aForeignFileCreatedDuringTheRaceIsNeverReplaced() throws Exception {
    Path target = dir.resolve(DirectoryAnchorSink.fileName(5));
    byte[] foreign = "foreign".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    DirectoryAnchorSink sink =
        new DirectoryAnchorSink(
            root,
            ID,
            (t, tmp) -> {
              Files.write(t, foreign);
              Files.createLink(t, tmp); // throws FileAlreadyExistsException
            });
    assertThatThrownBy(() -> sink.publish(anchor(5, 1)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("differs");
    assertThat(bytesOf(target)).isEqualTo(foreign);
    assertThat(names()).containsExactly(target.getFileName().toString());
  }

  @Test
  void theSameRaceWithIdenticalBytesSucceeds() throws Exception {
    DirectoryAnchorSink plain = new DirectoryAnchorSink(root, ID);
    Path other = Files.createTempDirectory(dir, "other");
    DirectoryAnchorSink.provision(other, ID);
    new DirectoryAnchorSink(other, ID).publish(anchor(5, 1));
    byte[] same = bytesOf(other.resolve(ID.value()).resolve(DirectoryAnchorSink.fileName(5)));
    DirectoryAnchorSink sink =
        new DirectoryAnchorSink(
            root,
            ID,
            (t, tmp) -> {
              Files.write(t, same);
              Files.createLink(t, tmp);
            });
    sink.publish(anchor(5, 1));
    assertThat(plain.latest()).contains(anchor(5, 1));
    assertThat(names().stream().filter(n -> n.startsWith(".tmp-"))).isEmpty();
  }

  @Test
  void withoutHardLinksTheAnchorIsPublishedByMove() throws Exception {
    DirectoryAnchorSink sink =
        new DirectoryAnchorSink(
            root,
            ID,
            (t, tmp) -> {
              throw new UnsupportedOperationException("no links");
            });
    sink.publish(anchor(7, 2));
    assertThat(names()).containsExactly(DirectoryAnchorSink.fileName(7));
    assertThat(sink.latest()).contains(anchor(7, 2));
  }

  @Test
  void aLinkFailureAfterTheTargetAppearedIsCheckedAgainstTheContent() throws Exception {
    Path other = Files.createTempDirectory(dir, "other");
    DirectoryAnchorSink.provision(other, ID);
    new DirectoryAnchorSink(other, ID).publish(anchor(8, 3));
    byte[] same = bytesOf(other.resolve(ID.value()).resolve(DirectoryAnchorSink.fileName(8)));
    DirectoryAnchorSink ok =
        new DirectoryAnchorSink(
            root,
            ID,
            (t, tmp) -> {
              Files.write(t, same);
              throw new java.nio.file.FileSystemException(t.toString(), null, "link failed");
            });
    ok.publish(anchor(8, 3));
    assertThat(ok.latest()).contains(anchor(8, 3));

    DirectoryAnchorSink bad =
        new DirectoryAnchorSink(
            root,
            ID,
            (t, tmp) -> {
              Files.write(t, "x".getBytes(java.nio.charset.StandardCharsets.UTF_8));
              throw new java.nio.file.FileSystemException(t.toString(), null, "link failed");
            });
    assertThatThrownBy(() -> bad.publish(anchor(9, 3)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("differs");
  }
}
