package in.buddyai.assistant.tests.storage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/**
 * Finds the sqlite-vec loadable extension for this OS/arch. It never touches the network (XQ-P0-07):
 * the archive must already be in the cache directory, put there by {@code scripts/fetch-sqlite-vec.sh}
 * (or {@code .ps1}), which verifies it against {@code sqlite-vec.sha256}. The checksum is verified
 * again here on every JVM start, and the library is extracted into a private temp dir.
 * Overrides: {@code -Dbuddyai.sqlitevec.path=/path/to/vec0.*} (library) and
 * {@code -Dbuddyai.sqlitevec.cache=<dir>} (archive cache). Production packaging belongs to
 * distribution (ADR-004).
 */
final class SqliteVecLocator {

  static final String VERSION = "0.1.9";

  private static Path resolved;

  private SqliteVecLocator() {}

  static synchronized Path locate() throws IOException {
    String override = System.getProperty("buddyai.sqlitevec.path");
    if (override != null && !override.isBlank()) {
      return Paths.get(override);
    }
    if (resolved != null) {
      return resolved;
    }
    String os = osName();
    String key = os + "-" + archName();
    String libName = "vec0." + (os.equals("macos") ? "dylib" : os.equals("windows") ? "dll" : "so");
    String archiveName = "sqlite-vec-" + VERSION + "-loadable-" + key + ".tar.gz";
    String cacheOverride = System.getProperty("buddyai.sqlitevec.cache");
    Path cacheDir =
        cacheOverride != null && !cacheOverride.isBlank()
            ? Paths.get(cacheOverride)
            : Paths.get(System.getProperty("user.home"), ".cache", "buddyai-test", "sqlite-vec", VERSION);
    Path checksums = Paths.get(System.getProperty("basedir", "."), "sqlite-vec.sha256");
    resolved = resolve(checksums, cacheDir, archiveName, libName);
    return resolved;
  }

  /** Verifies {@code cacheDir/archiveName} against {@code checksums} and extracts {@code libName}. */
  static Path resolve(Path checksums, Path cacheDir, String archiveName, String libName)
      throws IOException {
    String expected = pinned(checksums, archiveName);
    Path archivePath = cacheDir.resolve(archiveName);
    if (!Files.isRegularFile(archivePath)) {
      throw new IOException(
          "sqlite-vec archive "
              + archiveName
              + " not found in "
              + cacheDir
              + ". Tests never download it; run scripts/fetch-sqlite-vec.sh"
              + " (Windows: scripts/fetch-sqlite-vec.ps1) once, then re-run.");
    }
    byte[] archive = Files.readAllBytes(archivePath);
    String actual = sha256(archive);
    if (!actual.equals(expected)) {
      throw new IOException(
          "sqlite-vec archive checksum mismatch for "
              + archiveName
              + " (expected "
              + expected
              + ", got "
              + actual
              + "). Delete "
              + archivePath
              + " and re-run scripts/fetch-sqlite-vec.sh.");
    }
    Path libDir = Files.createTempDirectory("buddyai-sqlite-vec-");
    Path lib = libDir.resolve(libName);
    Files.write(lib, extract(archive, libName));
    libDir.toFile().deleteOnExit(); // hooks run in reverse order: file first, then its dir
    lib.toFile().deleteOnExit();
    return lib;
  }

  private static String pinned(Path checksums, String archiveName) throws IOException {
    if (!Files.isRegularFile(checksums)) {
      throw new IOException("Checksum file not found: " + checksums.toAbsolutePath());
    }
    for (String line : Files.readAllLines(checksums)) {
      String t = line.trim();
      if (t.isEmpty() || t.startsWith("#")) {
        continue;
      }
      String[] parts = t.split("\\s+", 2);
      if (parts.length == 2 && parts[1].trim().equals(archiveName)) {
        return parts[0].toLowerCase(Locale.ROOT);
      }
    }
    throw new IOException("No pinned checksum for " + archiveName + " in " + checksums);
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
