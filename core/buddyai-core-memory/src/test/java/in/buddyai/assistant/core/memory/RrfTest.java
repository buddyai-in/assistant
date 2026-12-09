package in.buddyai.assistant.core.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class RrfTest {

  private static List<String> ids(List<ReciprocalRankFusion.Fused> fused) {
    return fused.stream().map(ReciprocalRankFusion.Fused::id).toList();
  }

  @Test
  void singleArmKeepsOrderWithScoresOneOverKPlusRank() {
    var fused = ReciprocalRankFusion.fuse(List.of(List.of("a", "b", "c")));
    assertEquals(List.of("a", "b", "c"), ids(fused));
    assertEquals(1.0 / 61, fused.get(0).score(), 1e-12);
    assertEquals(1.0 / 62, fused.get(1).score(), 1e-12);
    assertEquals(1.0 / 63, fused.get(2).score(), 1e-12);
  }

  @Test
  void identicalArmsDoubleScoresAndKeepOrder() {
    var fused = ReciprocalRankFusion.fuse(List.of(List.of("a", "b"), List.of("a", "b")));
    assertEquals(List.of("a", "b"), ids(fused));
    assertEquals(2.0 / 61, fused.get(0).score(), 1e-12);
  }

  @Test
  void reversedPairTiesAndBreaksById() {
    var fused = ReciprocalRankFusion.fuse(List.of(List.of("b", "a"), List.of("a", "b")));
    assertEquals(List.of("a", "b"), ids(fused));
    assertEquals(fused.get(0).score(), fused.get(1).score());
  }

  @Test
  void consensusMiddleLosesToExtremes() {
    // a: 1/61+1/63, c: 1/63+1/61 (tie, a first), b: 2/62 (lower)
    var fused =
        ReciprocalRankFusion.fuse(List.of(List.of("a", "b", "c"), List.of("c", "b", "a")));
    assertEquals(List.of("a", "c", "b"), ids(fused));
  }

  @Test
  void idMissingFromOneArmStillScores() {
    // a 1/61, c 1/61 (tie -> a,c), b 1/62
    var fused = ReciprocalRankFusion.fuse(List.of(List.of("a", "b"), List.of("c")));
    assertEquals(List.of("a", "c", "b"), ids(fused));
  }

  @Test
  void sharedIdWinsOverSingleArmIds() {
    // z 1/63+1/61 first; x 1/61; w,y 1/62 tie -> w,y
    var fused = ReciprocalRankFusion.fuse(List.of(List.of("x", "y", "z"), List.of("z", "w")));
    assertEquals(List.of("z", "x", "w", "y"), ids(fused));
  }

  @Test
  void equalRankMultisetsInDifferentArmPositionsTieExactlyAndBreakById() {
    // Each id has ranks {1,2,3} in a different arm order; scores must be bit-identical.
    var fused =
        ReciprocalRankFusion.fuse(
            List.of(List.of("c", "a", "b"), List.of("b", "c", "a"), List.of("a", "b", "c")));
    assertEquals(List.of("a", "b", "c"), ids(fused));
    assertEquals(fused.get(0).score(), fused.get(1).score());
    assertEquals(fused.get(1).score(), fused.get(2).score());
  }

  @Test
  void fourArmsWithEqualRankMultisetsAreBitIdenticalAndTieBreakById() {
    // b: ranks (3,2,1,1), a: ranks (1,1,3,2): same multiset, different arm positions.
    // Summed in arm order the doubles differ in the last bit (b higher), so a plain
    // running sum would put b before a instead of the id tie-break.
    var fused =
        ReciprocalRankFusion.fuse(
            List.of(
                List.of("a", "f1", "b"),
                List.of("a", "b"),
                List.of("b", "f2", "a"),
                List.of("b", "a")));
    assertEquals(List.of("a", "b"), ids(fused).subList(0, 2));
    assertEquals(fused.get(0).score(), fused.get(1).score());
  }

  @Test
  void emptyInputsGiveEmptyResult() {
    assertTrue(ReciprocalRankFusion.fuse(List.of()).isEmpty());
    assertTrue(ReciprocalRankFusion.fuse(List.of(List.of(), List.of())).isEmpty());
  }

  @Test
  void orderIsDeterministicAcrossRepeatedCalls() {
    var arms = List.of(List.of("m", "k", "q", "a"), List.of("q", "z", "m"));
    var first = ReciprocalRankFusion.fuse(arms);
    for (int i = 0; i < 20; i++) {
      assertEquals(first, ReciprocalRankFusion.fuse(arms));
    }
  }

  @Test
  void duplicateIdWithinAnArmCountsOnlyAtFirstRank() {
    var fused = ReciprocalRankFusion.fuse(List.of(List.of("a", "a")));
    assertEquals(1, fused.size());
    assertEquals(1.0 / 61, fused.get(0).score(), 1e-12);
  }

  @Test
  void nullArmsRejected() {
    assertThrows(NullPointerException.class, () -> ReciprocalRankFusion.fuse(null));
  }
}
