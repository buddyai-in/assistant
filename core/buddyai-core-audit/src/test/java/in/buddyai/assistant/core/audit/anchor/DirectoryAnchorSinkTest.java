package in.buddyai.assistant.core.audit.anchor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.hash.Sha256Digest;
import in.buddyai.assistant.common.id.Ulid;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DirectoryAnchorSinkTest {

  @TempDir Path dir;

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
    assertThat(new DirectoryAnchorSink(dir).latest()).isEmpty();
  }

  @Test
  void publishWritesOneLowercaseHexFilePerAnchorAndLeavesNoTempFiles() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(dir);
    sink.publish(anchor(3, 0xAB));
    assertThat(names()).containsExactly("anchor-00000000000000000003.json");
    String text = Files.readString(dir.resolve("anchor-00000000000000000003.json"));
    assertThat(text).contains("\"signature\":\"" + "ab".repeat(64) + "\"");
    assertThat(sink.latest()).contains(anchor(3, 0xAB));
  }

  @Test
  void latestIsTheHighestSeqNotTheNewestFile() {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(dir);
    sink.publish(anchor(10, 1));
    sink.publish(anchor(2, 2));
    sink.publish(anchor(100, 3));
    sink.publish(anchor(9, 4));
    assertThat(sink.latest().orElseThrow().parsed().seq()).isEqualTo(100);
  }

  @Test
  void anExistingAnchorIsNeverOverwritten() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(dir);
    sink.publish(anchor(5, 1));
    Path file = dir.resolve("anchor-00000000000000000005.json");
    String before = Files.readString(file);
    assertThatThrownBy(() -> sink.publish(anchor(5, 2))).isInstanceOf(IllegalStateException.class);
    assertThat(Files.readString(file)).isEqualTo(before);
    assertThat(names()).hasSize(1);
  }

  @Test
  void republishingTheIdenticalAnchorIsAllowed() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(dir);
    sink.publish(anchor(5, 1));
    sink.publish(anchor(5, 1));
    assertThat(names()).hasSize(1);
  }

  @Test
  void unreadableFilesAreSkippedAndTempFilesIgnored() throws Exception {
    DirectoryAnchorSink sink = new DirectoryAnchorSink(dir);
    sink.publish(anchor(4, 1));
    Files.writeString(dir.resolve("anchor-00000000000000000009.json"), "garbage");
    Files.writeString(dir.resolve(".tmp-leftover"), "{}");
    assertThat(sink.latest().orElseThrow().parsed().seq()).isEqualTo(4);
  }

  @Test
  void aMissingDirectoryIsNeverCreated() {
    Path sub = dir.resolve("unmounted").resolve("anchors");
    DirectoryAnchorSink sink = new DirectoryAnchorSink(sub);
    assertThatThrownBy(() -> sink.publish(anchor(1, 1))).isInstanceOf(IllegalStateException.class);
    assertThat(Files.exists(dir.resolve("unmounted"))).isFalse();
    assertThat(sink.latest()).isEmpty();
  }

  @Test
  void aPreExistingFileAtTheTargetIsNeverReplaced() throws Exception {
    Path file = dir.resolve("anchor-00000000000000000006.json");
    Files.writeString(file, "someone else's file");
    DirectoryAnchorSink sink = new DirectoryAnchorSink(dir);
    assertThatThrownBy(() -> sink.publish(anchor(6, 1))).isInstanceOf(IllegalStateException.class);
    assertThat(Files.readString(file)).isEqualTo("someone else's file");
    assertThat(names()).containsExactly("anchor-00000000000000000006.json");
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
            dir,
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
    DirectoryAnchorSink plain = new DirectoryAnchorSink(dir);
    Path other = Files.createTempDirectory(dir, "other");
    new DirectoryAnchorSink(other).publish(anchor(5, 1));
    byte[] same = bytesOf(other.resolve(DirectoryAnchorSink.fileName(5)));
    DirectoryAnchorSink sink =
        new DirectoryAnchorSink(
            dir,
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
            dir,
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
    new DirectoryAnchorSink(other).publish(anchor(8, 3));
    byte[] same = bytesOf(other.resolve(DirectoryAnchorSink.fileName(8)));
    DirectoryAnchorSink ok =
        new DirectoryAnchorSink(
            dir,
            (t, tmp) -> {
              Files.write(t, same);
              throw new java.nio.file.FileSystemException(t.toString(), null, "link failed");
            });
    ok.publish(anchor(8, 3));
    assertThat(ok.latest()).contains(anchor(8, 3));

    DirectoryAnchorSink bad =
        new DirectoryAnchorSink(
            dir,
            (t, tmp) -> {
              Files.write(t, "x".getBytes(java.nio.charset.StandardCharsets.UTF_8));
              throw new java.nio.file.FileSystemException(t.toString(), null, "link failed");
            });
    assertThatThrownBy(() -> bad.publish(anchor(9, 3)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("differs");
  }
}
