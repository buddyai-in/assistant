package in.buddyai.assistant.core.storage;

import java.nio.file.Path;
import java.util.Objects;

/**
 * A sqlite-vec library whose archive {@link SqliteVecLocator} verified against the pinned checksum.
 * The constructor is package-private so a path from configuration or the environment cannot be
 * wrapped into one (ADR-004, ADR-006 section 1).
 */
public final class VerifiedVecLibrary {

  private final Path path;

  VerifiedVecLibrary(Path path) {
    this.path = Objects.requireNonNull(path, "path");
  }

  public Path path() {
    return path;
  }

  @Override
  public String toString() {
    return "VerifiedVecLibrary[" + path + "]";
  }
}
