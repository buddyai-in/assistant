package in.buddyai.assistant.contracts.trust;

import static in.buddyai.assistant.contracts.internal.Checks.nn;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;

import in.buddyai.assistant.common.id.Ulid;
import java.time.Instant;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

public record Provenance(
    String source,
    TrustLevel trust,
    PrivacyClass privacy,
    @Nullable Ulid originEventId,
    Instant observedAt) {

  private static final Pattern SOURCE =
      Pattern.compile("^(surface|connector|plugin|ha|frigate|cron|webhook|core|llm):[A-Za-z0-9._/-]{1,128}$");

  public Provenance {
    pattern("source", source, SOURCE);
    nn(trust, "trust");
    nn(privacy, "privacy");
    nn(observedAt, "observedAt");
  }
}
