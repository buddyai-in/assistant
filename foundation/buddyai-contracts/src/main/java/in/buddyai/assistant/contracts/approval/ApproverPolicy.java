package in.buddyai.assistant.contracts.approval;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

/** Factors are stored sorted by {@code name()} so the binding hash does not depend on input order. */
public record ApproverPolicy(String policyId, List<ApproverFactor> acceptedFactors, boolean stepUpRequired) {
  private static final Pattern POLICY_ID = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");

  public ApproverPolicy {
    pattern("policyId", policyId, POLICY_ID);
    nn(acceptedFactors, "acceptedFactors");
    require(!acceptedFactors.isEmpty(), "acceptedFactors must not be empty");
    require(new HashSet<>(acceptedFactors).size() == acceptedFactors.size(), "acceptedFactors must not contain duplicates");
    List<ApproverFactor> sorted = new ArrayList<>(List.copyOf(acceptedFactors));
    sorted.sort(Comparator.comparing(ApproverFactor::name));
    acceptedFactors = List.copyOf(sorted);
  }

  /** Canonical-JSON fragment (already key-order independent; canonicalized by the caller). */
  String json() {
    StringBuilder sb = new StringBuilder("{\"acceptedFactors\":[");
    for (int i = 0; i < acceptedFactors.size(); i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append('"').append(acceptedFactors.get(i).name()).append('"');
    }
    return sb.append("],\"policyId\":\"").append(policyId).append("\",\"stepUpRequired\":").append(stepUpRequired).append('}').toString();
  }
}
