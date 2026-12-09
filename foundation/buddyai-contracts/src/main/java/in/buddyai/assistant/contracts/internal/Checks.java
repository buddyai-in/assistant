package in.buddyai.assistant.contracts.internal;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Validation helpers for compact constructors (contracts-spec section 0). Not exported from the
 * module. Messages name the field only, never the offending value (values may be sensitive).
 */
public final class Checks {
  private Checks() {}

  public static <T> T nn(T value, String field) {
    return Objects.requireNonNull(value, field);
  }

  public static String pattern(String field, String value, Pattern p) {
    nn(value, field);
    if (!p.matcher(value).matches()) {
      throw new IllegalArgumentException(field + " does not match " + p.pattern());
    }
    return value;
  }

  public static String maxLen(String field, String value, int max) {
    nn(value, field);
    if (value.length() > max) {
      throw new IllegalArgumentException(field + " is longer than " + max);
    }
    return value;
  }

  public static String nonBlank(String field, String value, int max) {
    nn(value, field);
    if (value.isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
    return maxLen(field, value, max);
  }

  public static String nonBlankOrNull(String field, String value, int max) {
    return value == null ? null : nonBlank(field, value, max);
  }

  public static String maxLenOrNull(String field, String value, int max) {
    return value == null ? null : maxLen(field, value, max);
  }

  public static Instant secondPrecision(String field, Instant value) {
    nn(value, field);
    if (value.getNano() != 0) {
      throw new IllegalArgumentException(field + " must have second precision");
    }
    return value;
  }

  public static void require(boolean condition, String message) {
    if (!condition) {
      throw new IllegalArgumentException(message);
    }
  }

  public static <T> List<T> copyList(String field, List<T> value) {
    nn(value, field);
    return List.copyOf(value);
  }
}
