package in.buddyai.assistant.core.memory;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;

/**
 * Model and tokenizer bytes whose sha256 was computed over the very bytes held here, so a file changed on disk
 * after load has no effect (no check-then-use gap). Hand {@link #modelBuffer()} to ORT
 * {@code OrtEnvironment.createSession(ByteBuffer, options)} and {@link #tokenizerStream()} to
 * {@code HuggingFaceTokenizer.newInstance(InputStream, Map)}; never {@code newInstance(String)}, which uses the
 * hub. Thread-safe: the held data is never modified and each accessor returns an independent view.
 */
public final class VerifiedEmbeddingModel {

  private final ByteBuffer model; // direct, read-only, position 0
  private final byte[] tokenizer;

  VerifiedEmbeddingModel(ByteBuffer model, byte[] tokenizer) {
    this.model = model.asReadOnlyBuffer();
    this.tokenizer = tokenizer;
  }

  /** A new read-only direct view over the verified model, positioned at 0. */
  public ByteBuffer modelBuffer() {
    return model.duplicate();
  }

  /** A new stream over the verified tokenizer.json bytes. */
  public InputStream tokenizerStream() {
    return new ByteArrayInputStream(tokenizer);
  }
}
