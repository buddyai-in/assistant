package in.buddyai.assistant.core.memory;

import java.nio.file.Path;

/** A pinned model file is missing. The loader never downloads; run scripts/fetch-model (CP-P1-13). */
public final class ModelNotFoundException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public ModelNotFoundException(String file, Path dir) {
    super(
        "embedding model file '" + file + "' not found in " + dir
            + "; run scripts/fetch-model.sh (or .ps1) once. The application never downloads it.");
  }
}
