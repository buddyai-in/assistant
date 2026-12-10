package in.buddyai.assistant.core.audit.api;

import in.buddyai.assistant.common.id.Ulid;
import java.util.Objects;

/** Whose data key encrypts a record: the owner, the system (no personal data), or one person entity. */
public sealed interface SubjectRef {

  /** Value stored in {@code subject_keys.subject_id}. */
  String id();

  static SubjectRef owner() {
    return Owner.INSTANCE;
  }

  static SubjectRef system() {
    return SystemSubject.INSTANCE;
  }

  static SubjectRef entity(Ulid personId) {
    return new Entity(personId);
  }

  record Owner() implements SubjectRef {
    private static final Owner INSTANCE = new Owner();

    @Override
    public String id() {
      return "owner";
    }
  }

  record SystemSubject() implements SubjectRef {
    private static final SystemSubject INSTANCE = new SystemSubject();

    @Override
    public String id() {
      return "system";
    }
  }

  record Entity(Ulid personId) implements SubjectRef {
    public Entity {
      Objects.requireNonNull(personId, "personId");
    }

    @Override
    public String id() {
      return personId.value();
    }
  }
}
