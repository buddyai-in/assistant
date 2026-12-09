package in.buddyai.assistant.tests.storage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Finds the sqlite-vec loadable extension for this OS/arch. sqlite-vec is not on Maven Central, so
 * the pinned upstream release archive is downloaded once into a cache directory and verified against
 * a pinned SHA-256 before use. Override with {@code -Dbuddyai.sqlitevec.path=/path/to/vec0.*}.
 * (Production packaging of the native binaries belongs to distribution, ADR-004.)
 */
final class SqliteVecLocator {

  static final String VERSION = "0.1.9";

  /** SHA-256 of each release archive, copied from the upstream release checksums.txt for v0.1.9. */
  private static final Map<String, String> SHA256 =
      Map.of(
          "macos-aarch64", "8282126333399ddfe98bbbcc7a1936e7252625aac49df056a98be602e46bfd29",
          "macos-x86_64", "53ad76e400786515e2edcaed2f01271dda846316390b761fadbd2dcf56aa4713",
          "linux-x86_64", "b959baa1d8dc88861b1edb337b8587178cdcb12d60b4998f9d10b6a82052d5d7",
          "linux-aarch64", "ea03d39541e478fab5974253c461e1cb5d77742f69e40cf96e3fad5bc309a37c",
          "windows-x86_64", "51581189d52066b4dfc6631f6d7a3eab7dedc2260656ab09ca97ab3fb8165983");

  private static Path resolved;

  private SqliteVecLocator() {}

  static synchronized Path locate() throws IOException {
    String override = System.getProperty("buddyai.sqlitevec.path");
    if (override != null && !override.isBlank()) {
      return Paths.get(override);
    }
    String os = osName();
    String arch = archName();
    String key = os + "-" + arch;
    String expected = SHA256.get(key);
    if (expected == null) {
      throw new IOException("No pinned sqlite-vec build for " + key);
    }
    String libName = "vec0." + (os.equals("macos") ? "dylib" : os.equals("windows") ? "dll" : "so");
    if (resolved != null) {
      return resolved;
    }
    // Only the archive is cached; it is re-verified against the pinned SHA-256 on every JVM start
    // and extracted into a fresh private temp dir, so a tampered cache can never be loaded.
    Path cacheDir =
        Paths.get(System.getProperty("user.home"), ".cache", "buddyai-test", "sqlite-vec", VERSION, key);
    Path cachedArchive = cacheDir.resolve("sqlite-vec-" + VERSION + "-loadable-" + key + ".tar.gz");
    byte[] archive = null;
    if (Files.isRegularFile(cachedArchive)) {
      archive = Files.readAllBytes(cachedArchive);
      if (!sha256(archive).equals(expected)) {
        archive = null; // stale or tampered: fetch again
      }
    }
    if (archive == null) {
      String url =
          "https://github.com/asg017/sqlite-vec/releases/download/v"
              + VERSION
              + "/sqlite-vec-"
              + VERSION
              + "-loadable-"
              + key
              + ".tar.gz";
      archive = download(url);
      String actual = sha256(archive);
      if (!actual.equals(expected)) {
        throw new IOException("sqlite-vec archive checksum mismatch for " + key + ": " + actual);
      }
      Files.createDirectories(cacheDir);
      Path tmp = Files.createTempFile(cacheDir, "archive", ".tmp");
      Files.write(tmp, archive);
      Files.move(tmp, cachedArchive, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
    Path libDir = Files.createTempDirectory("buddyai-sqlite-vec-");
    Path lib = libDir.resolve(libName);
    Files.write(lib, extract(archive, libName));
    libDir.toFile().deleteOnExit(); // hooks run in reverse order: file first, then its dir
    lib.toFile().deleteOnExit();
    resolved = lib;
    return lib;
  }

  private static String osName() {
    String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
    if (os.contains("mac")) return "macos";
    if (os.contains("win")) return "windows";
    return "linux";
  }

  private static String archName() {
    String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
    return (arch.equals("aarch64") || arch.equals("arm64")) ? "aarch64" : "x86_64";
  }

  private static byte[] download(String url) throws IOException {
    try (HttpClient client =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(java.time.Duration.ofSeconds(30))
            .build()) {
      HttpResponse<byte[]> response =
          client.send(
              HttpRequest.newBuilder(URI.create(url))
                  .timeout(java.time.Duration.ofMinutes(3))
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofByteArray());
      if (response.statusCode() != 200) {
        throw new IOException("Download of " + url + " failed: HTTP " + response.statusCode());
      }
      return response.body();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while downloading " + url, e);
    }
  }

  private static String sha256(byte[] data) throws IOException {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IOException(e);
    }
  }

  /** Minimal ustar reader: returns the content of the entry named {@code wanted}. */
  private static byte[] extract(byte[] tarGz, String wanted) throws IOException {
    try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(tarGz))) {
      byte[] header = new byte[512];
      while (in.readNBytes(header, 0, 512) == 512) {
        if (header[0] == 0) {
          break;
        }
        String name = new String(header, 0, 100, StandardCharsets.US_ASCII).trim();
        int nul = name.indexOf('\0');
        if (nul >= 0) name = name.substring(0, nul);
        String sizeField = new String(header, 124, 12, StandardCharsets.US_ASCII).trim();
        int nulSize = sizeField.indexOf('\0');
        if (nulSize >= 0) sizeField = sizeField.substring(0, nulSize).trim();
        long size = Long.parseLong(sizeField, 8);
        byte[] data = in.readNBytes((int) size);
        in.skipNBytes((512 - (size % 512)) % 512);
        String base = name.substring(name.lastIndexOf('/') + 1);
        if (base.equals(wanted)) {
          return data;
        }
      }
    }
    throw new IOException("Entry " + wanted + " not found in sqlite-vec archive");
  }
}
