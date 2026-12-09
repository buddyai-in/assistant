package in.buddyai.assistant.contracts.event;

import static in.buddyai.assistant.contracts.internal.Checks.nonBlank;
import static in.buddyai.assistant.contracts.internal.Checks.pattern;
import static in.buddyai.assistant.contracts.internal.Checks.require;

import java.util.regex.Pattern;

/** Opaque local reference to an attachment (never a URL carrying credentials). */
public record AttachmentRef(String ref, String mediaType, long sizeBytes) {
  private static final Pattern MEDIA_TYPE = Pattern.compile("^[a-z]+/[A-Za-z0-9.+-]+$");
  private static final Pattern URL_WITH_USERINFO = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*://[^/?#]*@.*$");

  public AttachmentRef {
    nonBlank("ref", ref, 512);
    require(!URL_WITH_USERINFO.matcher(ref).matches(), "ref must not be a URL with credentials");
    pattern("mediaType", mediaType, MEDIA_TYPE);
    require(sizeBytes >= 0, "sizeBytes must not be negative");
  }
}
