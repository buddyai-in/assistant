package in.buddyai.assistant.core.memory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reciprocal Rank Fusion in pure Java, so ranking is engine-independent (ADR-004, ADR-006).
 * {@code score(id) = sum over arms of 1 / (k + rank)}, rank starting at 1, k = 60. Ties are
 * broken by id ascending, so the order is deterministic.
 */
public final class ReciprocalRankFusion {

  /** The RRF constant (ADR-004). */
  public static final int K = 60;

  /** A fused result. */
  public record Fused(String id, double score) {}

  private ReciprocalRankFusion() {}

  /**
   * Fuses ranked id lists (best first). An id absent from an arm contributes nothing for it; a
   * repeated id inside one arm counts only at its first rank. Inputs are not modified.
   */
  public static List<Fused> fuse(List<? extends List<String>> rankedArms) {
    Objects.requireNonNull(rankedArms, "rankedArms");
    Map<String, List<Integer>> ranksById = new LinkedHashMap<>();
    for (List<String> arm : rankedArms) {
      Objects.requireNonNull(arm, "arm");
      Set<String> seen = new HashSet<>();
      int rank = 0;
      for (String id : arm) {
        Objects.requireNonNull(id, "id");
        if (!seen.add(id)) {
          continue;
        }
        rank++;
        ranksById.computeIfAbsent(id, x -> new ArrayList<>()).add(rank);
      }
    }
    List<Fused> out = new ArrayList<>(ranksById.size());
    ranksById.forEach(
        (id, ranks) -> {
          // Fixed summation order (ranks ascending) so equal rank multisets give bit-identical
          // scores and the id tie-break, not floating-point noise, decides the order.
          Collections.sort(ranks);
          double score = 0;
          for (int r : ranks) {
            score += 1.0 / (K + r);
          }
          out.add(new Fused(id, score));
        });
    out.sort(Comparator.comparingDouble(Fused::score).reversed().thenComparing(Fused::id));
    return List.copyOf(out);
  }
}
