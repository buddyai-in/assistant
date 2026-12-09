package in.buddyai.assistant.core.storage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/**
 * Finds the sqlite-vec loadable extension for this OS/arch. It never touches the network and has no
 * system-property or environment override: the library comes only from an archive that
 * {@code scripts/fetch-sqlite-vec.sh} (or {@code .ps1}) placed in the distribution directory, and the
 * archive is verified against the pinned sha256 file on every call, then extracted into a private
 * temp dir (ADR-004, ADR-006 section 1). A loadable extension is native code, so no path from
 * configuration or the process environment may select it.
 */
public final class SqliteVecLocator {

  public static final String VERSION = "0.1.9";

  private SqliteVecLocator() {}

  /**
   * Locates the library for this platform. The pinned checksums are the {@code sqlite-vec.sha256}
   * resource of this module: a caller cannot supply its own, so it cannot obtain a
   * {@link VerifiedVecLibrary} for any other library.
   *
   * @param archiveDir the distribution (or cache) directory holding the fetched archives
   */
  public static VerifiedVecLibrary locate(Path archiveDir) throws IOException {
    String os = osName();
    String libName = "vec0." + (os.equals("macos") ? "dylib" : os.equals("windows") ? "dll" : "so");
    return resolve(bundledChecksums(), archiveDir, platformArchiveName(), libName);
  }

  static String platformArchiveName() {
    return "sqlite-vec-" + VERSION + "-loadable-" + osName() + "-" + archName() + ".tar.gz";
  }

  private static List<String> bundledChecksums() throws IOException {
    try (InputStream in = SqliteVecLocator.class.getResourceAsStream("/sqlite-vec.sha256")) {
      if (in == null) {
        throw new IOException("Bundled sqlite-vec.sha256 is missing from the core-storage jar");
      }
      return List.of(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R"));
    }
  }

  /** Test seam (package-private): verifies against an explicit checksum file. */
  static VerifiedVecLibrary resolve(Path checksums, Path cacheDir, String archiveName, String libName)
      throws IOException {
    if (!Files.isRegularFile(checksums)) {
      throw new IOException("Checksum file not found: " + checksums.toAbsolutePath());
    }
    return resolve(Files.readAllLines(checksums), cacheDir, archiveName, libName);
  }

  private static VerifiedVecLibrary resolve(
      List<String> checksumLines, Path cacheDir, String archiveName, String libName)
      throws IOException {
    String expected = pinned(checksumLines, archiveName);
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
    return new VerifiedVecLibrary(lib);
  }

  private static String pinned(List<String> lines, String archiveName) throws IOException {
    for (String line : lines) {
      String t = line.trim();
      if (t.isEmpty() || t.startsWith("#")) {
        continue;
      }
      String[] parts = t.split("\\s+", 2);
      if (parts.length == 2 && parts[1].trim().equals(archiveName)) {
        return parts[0].toLowerCase(Locale.ROOT);
      }
    }
    throw new IOException("No pinned checksum for " + archiveName);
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
