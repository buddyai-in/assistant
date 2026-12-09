package in.buddyai.assistant.common.result;

import java.util.Objects;
import java.util.function.Function;

/** Minimal success-or-error value for expected failures (no exceptions for control flow). */
public sealed interface Result<T, E> {

  record Ok<T, E>(T value) implements Result<T, E> {
    public Ok {
      Objects.requireNonNull(value, "value");
    }
  }

  record Err<T, E>(E error) implements Result<T, E> {
    public Err {
      Objects.requireNonNull(error, "error");
    }
  }

  static <T, E> Result<T, E> ok(T value) {
    return new Ok<>(value);
  }

  static <T, E> Result<T, E> err(E error) {
    return new Err<>(error);
  }

  default boolean isOk() {
    return this instanceof Ok<T, E>;
  }

  default <U> Result<U, E> map(Function<? super T, ? extends U> f) {
    return switch (this) {
      case Ok<T, E> ok -> new Ok<>(f.apply(ok.value()));
      case Err<T, E> err -> new Err<>(err.error());
    };
  }

  default <U> Result<U, E> flatMap(Function<? super T, ? extends Result<U, E>> f) {
    return switch (this) {
      case Ok<T, E> ok -> f.apply(ok.value());
      case Err<T, E> err -> new Err<>(err.error());
    };
  }

  default T orElse(T fallback) {
    return this instanceof Ok<T, E> ok ? ok.value() : fallback;
  }

  /** The value, or {@link IllegalStateException} naming the error type (error text is not echoed). */
  default T unwrap() {
    if (this instanceof Ok<T, E> ok) {
      return ok.value();
    }
    throw new IllegalStateException("unwrap on Err");
  }
}
