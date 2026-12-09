package in.buddyai.assistant.contracts.trust;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/** Union of the provenances that influenced a value (ADR-002). Duplicates removed, order canonical. */
public record Taint(List<Provenance> sources) {

  private static final Comparator<Provenance> ORDER =
      Comparator.comparing(Provenance::source)
          .thenComparing(p -> p.originEventId() == null ? "" : p.originEventId().value())
          .thenComparing(Provenance::observedAt)
          .thenComparing(Provenance::trust)
          .thenComparing(Provenance::privacy);

  public Taint {
    nn(sources, "sources");
    require(!sources.isEmpty(), "sources must not be empty");
    List<Provenance> sorted = new ArrayList<>(new LinkedHashSet<>(sources));
    sorted.sort(ORDER);
    sources = List.copyOf(sorted);
  }

  public static Taint of(Provenance... p) {
    return new Taint(List.of(p));
  }

  public Taint union(Taint other) {
    List<Provenance> all = new ArrayList<>(sources);
    all.addAll(other.sources);
    return new Taint(all);
  }

  public TrustLevel minTrust() {
    TrustLevel t = TrustLevel.TRUSTED_USER;
    for (Provenance p : sources) {
      t = TrustLevel.min(t, p.trust());
    }
    return t;
  }

  public PrivacyClass strictestPrivacy() {
    PrivacyClass c = PrivacyClass.CLOUD_OK;
    for (Provenance p : sources) {
      c = PrivacyClass.strictest(c, p.privacy());
    }
    return c;
  }

  public boolean containsUntrusted() {
    return sources.stream().anyMatch(p -> p.trust() == TrustLevel.UNTRUSTED_EXTERNAL);
  }
}
