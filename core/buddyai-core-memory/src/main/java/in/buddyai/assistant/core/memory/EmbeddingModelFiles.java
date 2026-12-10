package in.buddyai.assistant.core.memory;

import java.nio.file.Path;

/** Paths of a model and tokenizer whose sha256 has just been verified. Immutable. */
public record EmbeddingModelFiles(Path modelPath, Path tokenizerPath) {}
