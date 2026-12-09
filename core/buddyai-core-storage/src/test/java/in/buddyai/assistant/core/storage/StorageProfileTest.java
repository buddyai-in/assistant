package in.buddyai.assistant.core.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** CP-P1-05: one database per install, immutable profiles, no secrets in logs (ADR-006 section 2). */
class StorageProfileTest {

  @Test
  void defaultSqliteLivesUnderBuddyaiDataDirectory() {
    StorageProfile.Sqlite p = StorageProfile.defaultSqlite(Path.of("/home/u"), vec("/dist/vec0.so"));
    assertThat(p.databaseFile()).isEqualTo(Path.of("/home/u/.buddyai/data/buddyai.db"));
    assertThat(p.vecLibrary().path()).isEqualTo(Path.of("/dist/vec0.so"));
    assertThat(p.readPoolSize()).isBetween(1, 8);
  }

  @Test
  void postgresToStringNeverContainsPassword() {
    StorageProfile.PostgreSql p =
        new StorageProfile.PostgreSql("jdbc:postgresql://h/db", "user", "s3cret-pw", 4);
    assertThat(p.toString()).doesNotContain("s3cret-pw").contains("user");
  }

  @Test
  void invalidPoolSizesAreRejected() {
    assertThatThrownBy(() -> new StorageProfile.Sqlite(Path.of("a.db"), vec("v"), 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new StorageProfile.PostgreSql("jdbc:postgresql://h/db", "u", "p", 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void sqliteProfileRequiresVecLibrary() {
    assertThatThrownBy(() -> new StorageProfile.Sqlite(Path.of("a.db"), null, 2))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void verifiedVecLibraryCannotBeBuiltOutsideTheLocator() {
    assertThat(VerifiedVecLibrary.class.getConstructors()).isEmpty();
    assertThat(java.lang.reflect.Modifier.isFinal(VerifiedVecLibrary.class.getModifiers())).isTrue();
  }

  @Test
  void locatorReturnsVerifiedLibrary() throws Exception {
    // resolve() is the only public producer; its return type is the verified type, not Path
    assertThat(SqliteVecLocator.class.getMethod("locate", Path.class, Path.class).getReturnType())
        .isEqualTo(VerifiedVecLibrary.class);
  }

  private static VerifiedVecLibrary vec(String path) {
    return new VerifiedVecLibrary(Path.of(path)); // package-private: same package as the locator
  }
}
