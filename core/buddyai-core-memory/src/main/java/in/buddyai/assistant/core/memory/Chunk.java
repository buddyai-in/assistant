package in.buddyai.assistant.core.memory;

import in.buddyai.assistant.contracts.trust.PrivacyClass;
import in.buddyai.assistant.contracts.trust.TrustLevel;
import java.time.Instant;
import java.util.Objects;

/**
 * One episodic or semantic memory chunk (a {@code memory_chunks} row). Immutable. A chunk with
 * privacy class {@code NEVER_LOG} cannot be constructed, so it can never reach the database.
 *
 * @param id ULID, 26 characters
 * @param subjectId whose data this is ({@code owner}, {@code system} or a person entity id)
 * @param originEventId id of the event the chunk came from, or null
 * @param searchText Java-tokenised text for the full-text arm (ADR-006 section 6)
 * @param modelId embedding model that produced the stored vector, or null while not embedded
 * @param observedAt when the system observed the source event (never {@code occurredAt})
 */
public record Chunk(
    String id,
    String subjectId,
    String source,
    String originEventId,
    String content,
    String searchText,
    TrustLevel trustLevel,
    PrivacyClass privacyClass,
    VisibilityScope visibilityScope,
    String modelId,
    Instant observedAt,
    Instant createdAt) {

  public static final int ID_LENGTH = 26;

  public Chunk {
    Objects.requireNonNull(id, "id");
    if (id.length() != ID_LENGTH) {
      throw new IllegalArgumentException("id must be a " + ID_LENGTH + "-character ULID");
    }
    requireText(subjectId, "subjectId");
    requireText(source, "source");
    requireText(content, "content");
    Objects.requireNonNull(searchText, "searchText");
    Objects.requireNonNull(trustLevel, "trustLevel");
    Objects.requireNonNull(privacyClass, "privacyClass");
    if (privacyClass == PrivacyClass.NEVER_LOG) {
      throw new NeverLogContentException();
    }
    Objects.requireNonNull(visibilityScope, "visibilityScope");
    Objects.requireNonNull(observedAt, "observedAt");
    Objects.requireNonNull(createdAt, "createdAt");
    if (originEventId != null && originEventId.length() != ID_LENGTH) {
      throw new IllegalArgumentException(
          "originEventId must be a " + ID_LENGTH + "-character ULID");
    }
  }

  private static void requireText(String value, String name) {
    Objects.requireNonNull(value, name);
    if (value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
  }

  public static Builder builder() {
    return new Builder();
  }

  /** Helper to assemble a chunk; {@link #build()} validates. */
  public static final class Builder {
    private String id;
    private String subjectId;
    private String source;
    private String originEventId;
    private String content;
    private String searchText = "";
    private TrustLevel trustLevel;
    private PrivacyClass privacyClass;
    private VisibilityScope visibilityScope = VisibilityScope.DEFAULT;
    private String modelId;
    private Instant observedAt;
    private Instant createdAt;

    private Builder() {}

    public Builder id(String v) {
      this.id = v;
      return this;
    }

    public Builder subjectId(String v) {
      this.subjectId = v;
      return this;
    }

    public Builder source(String v) {
      this.source = v;
      return this;
    }

    public Builder originEventId(String v) {
      this.originEventId = v;
      return this;
    }

    public Builder content(String v) {
      this.content = v;
      return this;
    }

    public Builder searchText(String v) {
      this.searchText = v;
      return this;
    }

    public Builder trustLevel(TrustLevel v) {
      this.trustLevel = v;
      return this;
    }

    public Builder privacyClass(PrivacyClass v) {
      this.privacyClass = v;
      return this;
    }

    public Builder visibilityScope(VisibilityScope v) {
      this.visibilityScope = v;
      return this;
    }

    public Builder modelId(String v) {
      this.modelId = v;
      return this;
    }

    public Builder observedAt(Instant v) {
      this.observedAt = v;
      return this;
    }

    public Builder createdAt(Instant v) {
      this.createdAt = v;
      return this;
    }

    public Chunk build() {
      return new Chunk(
          id,
          subjectId,
          source,
          originEventId,
          content,
          searchText,
          trustLevel,
          privacyClass,
          visibilityScope,
          modelId,
          observedAt,
          createdAt);
    }
  }
}
