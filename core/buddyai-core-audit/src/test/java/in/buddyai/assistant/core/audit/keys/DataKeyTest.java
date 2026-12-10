package in.buddyai.assistant.core.audit.keys;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.id.Ulid;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

class DataKeyTest {
  private static Ulid id() {
    return Ulid.next(InstantSource.fixed(Instant.parse("2026-12-10T00:00:00Z")), new Random(1));
  }

  @Test
  void destroyZeroesTheKeyAndRefusesFurtherUse() {
    byte[] raw = new byte[32];
    Arrays.fill(raw, (byte) 7);
    DataKey k = new DataKey(id(), raw);
    assertThat(k.dek()).isEqualTo(raw);
    k.destroy();
    assertThatThrownBy(k::dek).isInstanceOf(IllegalStateException.class);
    k.destroy(); // idempotent
  }
}
