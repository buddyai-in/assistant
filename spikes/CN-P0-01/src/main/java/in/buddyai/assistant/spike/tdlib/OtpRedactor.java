package in.buddyai.assistant.spike.tdlib;

import java.util.regex.Pattern;

/**
 * Spike-grade OTP redaction (connector-spi-spec section 5: redaction happens inside the connector,
 * before any MessageReceived leaves it). Heuristic: a 4-8 digit code (optionally split by a single
 * dash/space) that either follows a code keyword or carries a provider prefix such as "G-".
 */
final class OtpRedactor {
  static final String MASK = "[REDACTED_OTP]";

  private static final String CODE = "\\d{3,4}[- ]?\\d{1,4}|\\d{4,8}";
  // keyword ... code (within 40 non-digit chars): "verification code is 482913", "OTP 1234-5678"
  private static final Pattern KEYWORD_THEN_CODE =
      Pattern.compile(
          "(?i)(\\b(?:code|otp|passcode|password|pin|token|verification|login)\\b[^\\d\\n]{0,40}?)(" + CODE + ")\\b");
  // provider-prefixed: "G-123456"
  private static final Pattern PREFIXED = Pattern.compile("\\b([A-Z]{1,3}-)(\\d{4,8})\\b");
  // code ... keyword: "482913 is your code"
  private static final Pattern CODE_THEN_KEYWORD =
      Pattern.compile("(?i)\\b(\\d{4,8})\\b(?=[^\\d\\n]{0,20}\\b(?:is your|code|otp)\\b)");

  private OtpRedactor() {}

  static String redact(String text) {
    String s = KEYWORD_THEN_CODE.matcher(text).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(m.group(1) + MASK));
    s = PREFIXED.matcher(s).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(m.group(1) + MASK));
    return CODE_THEN_KEYWORD.matcher(s).replaceAll(MASK);
  }
}
