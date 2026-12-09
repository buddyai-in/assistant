package in.buddyai.assistant.core.storage;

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

/** XQ-P0-07: the locator only reads a pre-fetched, checksum-verified archive and never downloads. */
class SqliteVecLocatorTest {

  private static final String ARCHIVE = "sqlite-vec-9.9.9-loadable-test-key.tar.gz";

  @TempDir Path tmp;

  @Test
  void missingArchiveFailsWithMessagePointingToFetchScript() throws Exception {
    Path sums = checksums(sha256(new byte[] {1}));
    assertThatThrownBy(() -> SqliteVecLocator.resolve(sums, tmp.resolve("cache"), ARCHIVE, "vec0.so"))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("scripts/fetch-sqlite-vec.sh")
        .hasMessageContaining("fetch-sqlite-vec.ps1")
        .hasMessageContaining(ARCHIVE);
  }

  @Test
  void tamperedArchiveIsRejected() throws Exception {
    byte[] good = tarGz("vec0.so", "genuine".getBytes(StandardCharsets.UTF_8));
    Path sums = checksums(sha256(good));
    Path cache = Files.createDirectories(tmp.resolve("cache"));
    Files.write(cache.resolve(ARCHIVE), tarGz("vec0.so", "evil".getBytes(StandardCharsets.UTF_8)));
    assertThatThrownBy(() -> SqliteVecLocator.resolve(sums, cache, ARCHIVE, "vec0.so"))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("checksum mismatch");
  }

  @Test
  void archiveWithoutPinnedChecksumIsRejected() throws Exception {
    Path sums = Files.writeString(tmp.resolve("sums"), "# nothing pinned\n");
    Path cache = Files.createDirectories(tmp.resolve("cache"));
    Files.write(cache.resolve(ARCHIVE), tarGz("vec0.so", new byte[] {1}));
    assertThatThrownBy(() -> SqliteVecLocator.resolve(sums, cache, ARCHIVE, "vec0.so"))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("No pinned checksum");
  }

  @Test
  void verifiedArchiveIsExtracted() throws Exception {
    byte[] good = tarGz("sub/vec0.so", "genuine".getBytes(StandardCharsets.UTF_8));
    Path sums = checksums(sha256(good));
    Path cache = Files.createDirectories(tmp.resolve("cache"));
    Files.write(cache.resolve(ARCHIVE), good);
    Path lib = SqliteVecLocator.resolve(sums, cache, ARCHIVE, "vec0.so").path();
    assertThat(Files.readString(lib)).isEqualTo("genuine");
  }

  @Test
  void publicSurfaceTakesNoCallerSuppliedChecksumFile() {
    for (java.lang.reflect.Method m : SqliteVecLocator.class.getDeclaredMethods()) {
      if (java.lang.reflect.Modifier.isPublic(m.getModifiers())) {
        assertThat(m.getName()).isNotEqualTo("resolve");
        assertThat(java.util.Arrays.stream(m.getParameterTypes()).filter(Path.class::equals).count())
            .isLessThanOrEqualTo(1);
      }
    }
  }

  @Test
  void pinnedChecksumsShipAsAClasspathResourceCoveringThisPlatform() throws Exception {
    try (var in = SqliteVecLocator.class.getResourceAsStream("/sqlite-vec.sha256")) {
      assertThat(in).isNotNull();
      assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8))
          .contains(SqliteVecLocator.platformArchiveName());
    }
  }

  @Test
  void aTamperedArchiveNeverYieldsAVerifiedLibrary() throws Exception {
    Path dir = Files.createDirectories(tmp.resolve("dist"));
    Files.write(
        dir.resolve(SqliteVecLocator.platformArchiveName()),
        tarGz("vec0.so", "evil".getBytes(StandardCharsets.UTF_8)));
    assertThatThrownBy(() -> SqliteVecLocator.locate(dir))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("checksum mismatch");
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
