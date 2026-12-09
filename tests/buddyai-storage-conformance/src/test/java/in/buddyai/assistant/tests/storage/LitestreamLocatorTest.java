package in.buddyai.assistant.tests.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** CP-P1-04 (ADR-008 section 3): pinned Litestream binary per OS/arch, verified, never downloaded by tests. */
class LitestreamLocatorTest {

  private static final String ARCHIVE = "litestream-9.9.9-linux-x86_64.tar.gz";

  @TempDir Path tmp;

  @Test
  void rightArchivePerOsAndArch() {
    String v = LitestreamLocator.VERSION;
    assertThat(LitestreamLocator.archiveName("linux", "amd64")).isEqualTo("litestream-" + v + "-linux-x86_64.tar.gz");
    assertThat(LitestreamLocator.archiveName("Linux", "x86_64")).isEqualTo("litestream-" + v + "-linux-x86_64.tar.gz");
    assertThat(LitestreamLocator.archiveName("linux", "aarch64")).isEqualTo("litestream-" + v + "-linux-arm64.tar.gz");
    assertThat(LitestreamLocator.archiveName("Mac OS X", "aarch64")).isEqualTo("litestream-" + v + "-darwin-arm64.tar.gz");
    assertThat(LitestreamLocator.archiveName("Mac OS X", "x86_64")).isEqualTo("litestream-" + v + "-darwin-x86_64.tar.gz");
  }

  @Test
  void windowsHasNoBuild() {
    assertThatThrownBy(() -> LitestreamLocator.archiveName("Windows 11", "amd64"))
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessageContaining("ADR-008");
  }

  @Test
  void everyPinnedSupportedPlatformHasAChecksumInTheRepoFile() throws Exception {
    Path sums = Path.of(System.getProperty("basedir", "."), "litestream.sha256");
    for (String[] p : new String[][] {{"linux", "amd64"}, {"linux", "arm64"}, {"mac", "arm64"}, {"mac", "x86_64"}}) {
      String name = LitestreamLocator.archiveName(p[0], p[1]);
      assertThat(LitestreamLocator.pinned(sums, name)).as(name).matches("[0-9a-f]{64}");
    }
  }

  @Test
  void wrongHashFailsClosed() throws Exception {
    byte[] good = tarGz("litestream", "genuine".getBytes(StandardCharsets.UTF_8));
    Path sums = checksums(sha256(good));
    Path cache = Files.createDirectories(tmp.resolve("cache"));
    Files.write(cache.resolve(ARCHIVE), tarGz("litestream", "evil".getBytes(StandardCharsets.UTF_8)));
    assertThatThrownBy(() -> LitestreamLocator.resolve(sums, cache, ARCHIVE))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("checksum mismatch");
  }

  @Test
  void missingArchivePointsToFetchScript() throws Exception {
    Path sums = checksums(sha256(new byte[] {1}));
    assertThatThrownBy(() -> LitestreamLocator.resolve(sums, tmp.resolve("cache"), ARCHIVE))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("scripts/fetch-litestream.sh")
        .hasMessageContaining(ARCHIVE);
  }

  @Test
  void unpinnedArchiveIsRejected() throws Exception {
    Path sums = Files.writeString(tmp.resolve("sums"), "# nothing pinned\n");
    Path cache = Files.createDirectories(tmp.resolve("cache"));
    Files.write(cache.resolve(ARCHIVE), tarGz("litestream", new byte[] {1}));
    assertThatThrownBy(() -> LitestreamLocator.resolve(sums, cache, ARCHIVE))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("No pinned checksum");
  }

  @Test
  void verifiedArchiveYieldsAnExecutableBinary() throws Exception {
    byte[] good = tarGz("litestream", "genuine".getBytes(StandardCharsets.UTF_8));
    Path sums = checksums(sha256(good));
    Path cache = Files.createDirectories(tmp.resolve("cache"));
    Files.write(cache.resolve(ARCHIVE), good);
    Path bin = LitestreamLocator.resolve(sums, cache, ARCHIVE);
    assertThat(Files.readString(bin)).isEqualTo("genuine");
    assertThat(Files.isExecutable(bin)).isTrue();
  }

  private Path checksums(String sha) throws IOException {
    return Files.writeString(tmp.resolve("sums"), "# header\n" + sha + "  " + ARCHIVE + "\n");
  }

  private static String sha256(byte[] data) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
  }

  /** Builds a one-entry ustar archive, gzipped. */
  private static byte[] tarGz(String name, byte[] content) throws IOException {
    byte[] header = new byte[512];
    byte[] n = name.getBytes(StandardCharsets.US_ASCII);
    System.arraycopy(n, 0, header, 0, n.length);
    byte[] size = String.format("%011o", content.length).getBytes(StandardCharsets.US_ASCII);
    System.arraycopy(size, 0, header, 124, size.length);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
      gz.write(header);
      gz.write(content);
      gz.write(new byte[(512 - content.length % 512) % 512]);
      gz.write(new byte[1024]);
    }
    return out.toByteArray();
  }
}
