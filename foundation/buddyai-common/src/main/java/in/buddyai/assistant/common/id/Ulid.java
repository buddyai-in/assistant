package in.buddyai.assistant.common.id;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Objects;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/**
 * ULID: 48-bit millisecond timestamp + 80 random bits, Crockford base32, 26 chars. Ids generated
 * within the same millisecond are strictly increasing (random part is incremented).
 */
public record Ulid(String value) implements Comparable<Ulid> {
  private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
  private static final Pattern FORMAT = Pattern.compile("^[0-7][0-9A-HJKMNP-TV-Z]{25}$");
  private static final Object LOCK = new Object();
  private static long lastMillis = -1;
  private static long lastHi; // top 16 bits of the 80-bit random part
  private static long lastLo; // low 64 bits

  public Ulid {
    Objects.requireNonNull(value, "value");
    if (!FORMAT.matcher(value).matches()) {
      throw new IllegalArgumentException("value is not a valid ULID");
    }
  }

  @JsonCreator
  public static Ulid parse(String s) {
    return new Ulid(s);
  }

  /**
   * Next id. Monotonic within one millisecond. If the clock moves backwards the new id simply carries
   * the earlier timestamp (ordering across clock regressions is not guaranteed).
   */
  public static Ulid next(InstantSource clock, RandomGenerator rng) {
    long millis = clock.instant().toEpochMilli();
    if (millis < 0 || millis >= (1L << 48)) {
      throw new IllegalArgumentException("timestamp out of 48-bit range");
    }
    long hi;
    long lo;
    synchronized (LOCK) {
      if (millis == lastMillis) {
        lo = lastLo + 1;
        hi = lastHi;
        if (lo == 0) { // carry out of the low 64 bits
          hi++;
          if (hi > 0xFFFFL) {
            throw new IllegalStateException("ULID random part exhausted within one millisecond");
          }
        }
      } else {
        hi = rng.nextInt() & 0xFFFFL;
        lo = rng.nextLong();
      }
      lastMillis = millis;
      lastHi = hi;
      lastLo = lo;
    }
    long high64 = (millis << 16) | hi;
    return new Ulid(encode(high64, lo));
  }

  public Instant timestamp() {
    long ms = 0;
    for (int i = 0; i < 10; i++) {
      ms = (ms << 5) | ALPHABET.indexOf(value.charAt(i));
    }
    return Instant.ofEpochMilli(ms);
  }

  @Override
  public int compareTo(Ulid o) {
    return value.compareTo(o.value);
  }

  @JsonValue
  public String json() {
    return value;
  }

  @Override
  public String toString() {
    return value;
  }

  private static String encode(long high, long low) {
    char[] out = new char[26];
    for (int i = 0; i < 26; i++) {
      int shift = 5 * (25 - i);
      long bits;
      if (shift >= 64) {
        bits = high >>> (shift - 64);
      } else if (shift + 5 <= 64) {
        bits = low >>> shift;
      } else {
        bits = (low >>> shift) | (high << (64 - shift));
      }
      out[i] = ALPHABET.charAt((int) (bits & 31));
    }
    return new String(out);
  }
}
