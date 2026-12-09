package in.buddyai.assistant.common.id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.time.MutableInstantSource;
import java.time.Instant;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class UlidTest {
  private static final Pattern FORMAT = Pattern.compile("^[0-7][0-9A-HJKMNP-TV-Z]{25}$");

  @Test
  void matchesFormat() {
    var clock = new MutableInstantSource(Instant.parse("2026-12-09T10:00:00Z"));
    Ulid u = Ulid.next(clock, new Random(1));
    assertThat(u.value()).matches(FORMAT);
    assertThat(u.value()).hasSize(26);
  }

  @Test
  void timestampRoundTrip() {
    Instant t = Instant.parse("2026-12-09T10:20:00.123Z");
    Ulid u = Ulid.next(new MutableInstantSource(t), new Random(2));
    assertThat(u.timestamp()).isEqualTo(t);
    assertThat(Ulid.parse(u.value()).timestamp()).isEqualTo(t);
    // maximum 48-bit timestamp and epoch zero
    assertThat(Ulid.next(new MutableInstantSource(Instant.ofEpochMilli(0)), new Random(3)).timestamp())
        .isEqualTo(Instant.EPOCH);
    Instant max = Instant.ofEpochMilli((1L << 48) - 1);
    assertThat(Ulid.next(new MutableInstantSource(max), new Random(4)).timestamp()).isEqualTo(max);
  }

  @Test
  void specExampleIdsParse() {
    Ulid u = Ulid.parse("01JF8Z5Q4N3XKJ2M7V9T6RWBCD");
    assertThat(u.value()).isEqualTo("01JF8Z5Q4N3XKJ2M7V9T6RWBCD");
    assertThat(u.timestamp()).isAfter(Instant.parse("2020-01-01T00:00:00Z"));
  }

  @Test
  void tenThousandIdsInOneMillisecondAreStrictlyIncreasing() {
    var clock = new MutableInstantSource(Instant.parse("2026-12-09T11:00:00Z"));
    RandomGenerator rng = new Random(42);
    Ulid prev = null;
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < 10_000; i++) {
      Ulid u = Ulid.next(clock, rng);
      assertThat(u.value()).matches(FORMAT);
      if (prev != null) {
        assertThat(u).isGreaterThan(prev);
        assertThat(u.value().compareTo(prev.value())).isPositive();
      }
      assertThat(seen.add(u.value())).isTrue();
      prev = u;
    }
  }

  @Test
  void laterMillisecondSortsAfter() {
    var clock = new MutableInstantSource(Instant.parse("2026-12-09T12:00:00Z"));
    Ulid a = Ulid.next(clock, new Random(5));
    clock.advance(java.time.Duration.ofMillis(1));
    Ulid b = Ulid.next(clock, new Random(5));
    assertThat(b).isGreaterThan(a);
  }

  @Test
  void randomOverflowWithinOneMillisecondFailsLoudly() {
    var clock = new MutableInstantSource(Instant.parse("2026-12-09T13:00:00Z"));
    RandomGenerator allOnes =
        new RandomGenerator() {
          @Override
          public long nextLong() {
            return -1L;
          }

          @Override
          public int nextInt() {
            return -1;
          }
        };
    Ulid.next(clock, allOnes);
    assertThatThrownBy(() -> Ulid.next(clock, allOnes)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void rejectsMalformed() {
    for (String bad :
        new String[] {
          "", "01JF8Z5Q4N3XKJ2M7V9T6RWBC", "01JF8Z5Q4N3XKJ2M7V9T6RWBCDE", "81JF8Z5Q4N3XKJ2M7V9T6RWBCD",
          "01jf8z5q4n3xkj2m7v9t6rwbcd", "01JF8Z5Q4N3XKJ2M7V9T6RWBCI", "01JF8Z5Q4N3XKJ2M7V9T6RWBCU"
        }) {
      assertThatThrownBy(() -> Ulid.parse(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> new Ulid(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new Ulid(null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void jacksonStringForm() {
    var m = BuddyJson.mapper();
    Ulid u = Ulid.parse("01JF8Z5Q4N3XKJ2M7V9T6RWBCD");
    assertThat(m.writeValueAsString(u)).isEqualTo("\"01JF8Z5Q4N3XKJ2M7V9T6RWBCD\"");
    assertThat(m.readValue("\"01JF8Z5Q4N3XKJ2M7V9T6RWBCD\"", Ulid.class)).isEqualTo(u);
  }

  @Test
  void runsAsNamedJpmsModule() {
    Module m = Ulid.class.getModule();
    assertThat(m.isNamed()).isTrue();
    assertThat(m.getName()).isEqualTo("in.buddyai.assistant.common");
    assertThat(m.getDescriptor().exports().stream().map(e -> e.source()).toList())
        .contains(
            "in.buddyai.assistant.common.json",
            "in.buddyai.assistant.common.hash",
            "in.buddyai.assistant.common.id",
            "in.buddyai.assistant.common.result");
  }
}
