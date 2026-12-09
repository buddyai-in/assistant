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
 * Finds the pinned Litestream binary for this OS/arch (CP-P1-04, ADR-008 section 3). Same pattern as
 * {@code SqliteVecLocator} (core-storage): never touches the network; the archive must be in the cache, put there by
 * {@code scripts/fetch-litestream.sh}, and is verified against {@code litestream.sha256} on every call
 * (fails closed). Linux and macOS only: Litestream has no official Windows build we use.
 * Overrides: {@code -Dbuddyai.litestream.cache=<dir>}.
 */
final class LitestreamLocator {

  static final String VERSION = "0.5.20";

  private static Path resolved;

  private LitestreamLocator() {}

  static synchronized Path locate() throws IOException {
    if (resolved != null) {
      return resolved;
    }
    String archive = archiveName(System.getProperty("os.name"), System.getProperty("os.arch"));
    String cacheOverride = System.getProperty("buddyai.litestream.cache");
    Path cacheDir =
        cacheOverride != null && !cacheOverride.isBlank()
            ? Paths.get(cacheOverride)
            : Paths.get(System.getProperty("user.home"), ".cache", "buddyai-test", "litestream", VERSION);
    Path checksums = Paths.get(System.getProperty("basedir", "."), "litestream.sha256");
    resolved = resolve(checksums, cacheDir, archive);
    return resolved;
  }

  /** Archive file name for an OS and architecture as reported by {@code os.name} and {@code os.arch}. */
  static String archiveName(String osName, String osArch) {
    String os = osName.toLowerCase(Locale.ROOT);
    String platform;
    if (os.contains("mac") || os.contains("darwin")) {
      platform = "darwin";
    } else if (os.contains("win")) {
      throw new UnsupportedOperationException(
          "Litestream is not used on Windows (ADR-008 section 3): use SnapshotBackup (VACUUM INTO) instead");
    } else {
      platform = "linux";
    }
    String arch = osArch.toLowerCase(Locale.ROOT);
    String cpu = (arch.equals("aarch64") || arch.equals("arm64")) ? "arm64" : "x86_64";
    return "litestream-" + VERSION + "-" + platform + "-" + cpu + ".tar.gz";
  }

  /** Verifies {@code cacheDir/archiveName} against {@code checksums} and extracts the executable. */
  static Path resolve(Path checksums, Path cacheDir, String archiveName) throws IOException {
    String expected = pinned(checksums, archiveName);
    Path archivePath = cacheDir.resolve(archiveName);
    if (!Files.isRegularFile(archivePath)) {
      throw new IOException(
          "Litestream archive "
              + archiveName
              + " not found in "
              + cacheDir
              + ". Tests never download it; run scripts/fetch-litestream.sh once, then re-run.");
    }
    byte[] archive = Files.readAllBytes(archivePath);
    String actual = sha256(archive);
    if (!actual.equals(expected)) {
      throw new IOException(
          "Litestream archive checksum mismatch for "
              + archiveName
              + " (expected "
              + expected
              + ", got "
              + actual
              + "). Delete "
              + archivePath
              + " and re-run scripts/fetch-litestream.sh.");
    }
    Path binDir = Files.createTempDirectory("buddyai-litestream-");
    Path bin = binDir.resolve("litestream");
    Files.write(bin, extract(archive, "litestream"));
    if (!bin.toFile().setExecutable(true, true)) {
      throw new IOException("Cannot mark " + bin + " executable");
    }
    binDir.toFile().deleteOnExit(); // hooks run in reverse order: file first, then its dir
    bin.toFile().deleteOnExit();
    return bin;
  }

  static String pinned(Path checksums, String archiveName) throws IOException {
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

  private static String sha256(byte[] data) throws IOException {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IOException(e);
    }
  }

  /** Minimal ustar reader: returns the content of the entry whose base name is {@code wanted}. */
  private static byte[] extract(byte[] tarGz, String wanted) throws IOException {
    try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(tarGz))) {
      byte[] header = new byte[512];
      while (in.readNBytes(header, 0, 512) == 512) {
        if (header[0] == 0) {
          break;
        }
        String name = new String(header, 0, 100, StandardCharsets.US_ASCII);
        int nul = name.indexOf('\0');
        if (nul >= 0) name = name.substring(0, nul);
        String sizeField = new String(header, 124, 12, StandardCharsets.US_ASCII);
        int nulSize = sizeField.indexOf('\0');
        if (nulSize >= 0) sizeField = sizeField.substring(0, nulSize);
        long size = Long.parseLong(sizeField.trim(), 8);
        byte[] data = in.readNBytes((int) size);
        in.skipNBytes((512 - (size % 512)) % 512);
        String base = name.trim().substring(name.trim().lastIndexOf('/') + 1);
        if (base.equals(wanted)) {
          return data;
        }
      }
    }
    throw new IOException("Entry " + wanted + " not found in Litestream archive");
  }
}
