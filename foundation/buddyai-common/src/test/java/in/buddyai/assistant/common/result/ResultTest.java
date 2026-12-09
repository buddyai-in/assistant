package in.buddyai.assistant.common.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ResultTest {

  @Test
  void okAndErr() {
    Result<Integer, String> ok = Result.ok(3);
    Result<Integer, String> err = Result.err("boom");
    assertThat(ok.isOk()).isTrue();
    assertThat(err.isOk()).isFalse();
    assertThat(ok).isEqualTo(new Result.Ok<Integer, String>(3));
    assertThat(err).isEqualTo(new Result.Err<Integer, String>("boom"));
  }

  @Test
  void mapAndFlatMap() {
    Result<Integer, String> ok = Result.ok(3);
    assertThat(ok.map(x -> x + 1)).isEqualTo(Result.ok(4));
    assertThat(ok.flatMap(x -> Result.<Integer, String>err("no"))).isEqualTo(Result.err("no"));
    Result<Integer, String> err = Result.err("boom");
    assertThat(err.map(x -> x + 1)).isEqualTo(Result.err("boom"));
    assertThat(err.flatMap(x -> Result.<Integer, String>ok(1))).isEqualTo(Result.err("boom"));
  }

  @Test
  void orElseAndUnwrap() {
    assertThat(Result.<Integer, String>err("x").orElse(9)).isEqualTo(9);
    assertThat(Result.<Integer, String>ok(1).orElse(9)).isEqualTo(1);
    assertThat(Result.<Integer, String>ok(1).unwrap()).isEqualTo(1);
    assertThatThrownBy(() -> Result.<Integer, String>err("x").unwrap())
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void nullsRejected() {
    assertThatThrownBy(() -> Result.ok(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Result.err(null)).isInstanceOf(NullPointerException.class);
  }
}
