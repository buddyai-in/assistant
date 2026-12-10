package in.buddyai.assistant.core.audit.crypto;

import in.buddyai.assistant.common.json.BuddyJson;
import in.buddyai.assistant.common.json.CanonicalJson;
import in.buddyai.assistant.common.json.Jcs;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * AES-256-GCM payload encryption (ADR-007 section 2). Stored bytes are {@code nonce(12) ||
 * ciphertext || tag(16)}. {@code NEVER_LOG} pointers are replaced by a DEK-keyed HMAC marker before
 * encryption. Pure Java; the DEK is supplied by the caller and never retained.
 */
public final class PayloadCipher {
  public static final int NONCE_BYTES = 12;
  public static final int TAG_BITS = 128;
  public static final int MAX_PAYLOAD_BYTES = 16 * 1024;
  static final byte[] REDACT_INFO = "buddyai/audit/redact/v1".getBytes(StandardCharsets.UTF_8);

  private final SecureRandom random;

  public PayloadCipher(SecureRandom random) {
    this.random = Objects.requireNonNull(random, "random");
  }

  public byte[] encrypt(byte[] dek, PayloadAad aad, CanonicalJson payload, Set<String> neverLogPointers) {
    return encrypt(dek, aad, payload, neverLogPointers, null);
  }

  /**
   * Redacts, then adds the top-level {@code "correlationId"} member when non-null (ADR-007
   * Amendment 2), then JCS, the size check and encryption. The payload must be a JSON object without
   * a top-level {@code correlationId} member.
   */
  public byte[] encrypt(
      byte[] dek,
      PayloadAad aad,
      CanonicalJson payload,
      Set<String> neverLogPointers,
      in.buddyai.assistant.common.id.Ulid correlationId) {
    if (!payload.isObject()) {
      throw new IllegalArgumentException("audit payload must be a JSON object");
    }
    if (payload.toTree().has("correlationId")) {
      throw new IllegalArgumentException("payload must not contain a top-level correlationId member");
    }
    byte[] nonce = new byte[NONCE_BYTES];
    random.nextBytes(nonce);
    CanonicalJson redacted = redact(dek, payload, neverLogPointers);
    if (correlationId != null) {
      JsonNode tree = redacted.toTree();
      ((ObjectNode) tree).put("correlationId", correlationId.value());
      redacted = CanonicalJson.of(tree);
    }
    return encryptWithNonce(dek, aad, redacted, nonce);
  }

  /** Visible for golden-vector tests: no redaction, caller-chosen nonce. Never reuse a nonce. */
  byte[] encryptWithNonce(byte[] dek, PayloadAad aad, CanonicalJson plaintext, byte[] nonce) {
    requireDek(dek);
    if (nonce.length != NONCE_BYTES) {
      throw new IllegalArgumentException("nonce must be 12 bytes");
    }
    byte[] plain = plaintext.utf8();
    if (plain.length > MAX_PAYLOAD_BYTES) {
      throw new IllegalArgumentException("payload exceeds " + MAX_PAYLOAD_BYTES + " bytes");
    }
    try {
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(dek, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
      c.updateAAD(aad.bytes());
      byte[] ct = c.doFinal(plain);
      byte[] out = new byte[NONCE_BYTES + ct.length];
      System.arraycopy(nonce, 0, out, 0, NONCE_BYTES);
      System.arraycopy(ct, 0, out, NONCE_BYTES, ct.length);
      return out;
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("AES-GCM encryption failed", e);
    }
  }

  /** @throws AEADBadTagException if the key, AAD, nonce, ciphertext or tag is wrong */
  public CanonicalJson decrypt(byte[] dek, PayloadAad aad, byte[] stored) throws AEADBadTagException {
    requireDek(dek);
    if (stored.length < NONCE_BYTES + TAG_BITS / 8) {
      throw new AEADBadTagException("stored payload too short");
    }
    try {
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(
          Cipher.DECRYPT_MODE,
          new SecretKeySpec(dek, "AES"),
          new GCMParameterSpec(TAG_BITS, stored, 0, NONCE_BYTES));
      c.updateAAD(aad.bytes());
      byte[] plain = c.doFinal(stored, NONCE_BYTES, stored.length - NONCE_BYTES);
      return CanonicalJson.of(new String(plain, StandardCharsets.UTF_8));
    } catch (AEADBadTagException e) {
      throw e;
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("AES-GCM decryption failed", e);
    }
  }

  /** HKDF-SHA256(IKM = dek, salt = 32 zero bytes, info = "buddyai/audit/redact/v1", L = 32). */
  static byte[] redactKey(byte[] dek) {
    requireDek(dek);
    byte[] prk = hmac(new byte[32], dek);
    byte[] in = new byte[REDACT_INFO.length + 1];
    System.arraycopy(REDACT_INFO, 0, in, 0, REDACT_INFO.length);
    in[REDACT_INFO.length] = 1;
    return hmac(prk, in);
  }

  static CanonicalJson redact(byte[] dek, CanonicalJson payload, Set<String> pointers) {
    if (pointers.isEmpty()) {
      return payload;
    }
    byte[] key = redactKey(dek);
    JsonNode root = payload.toTree(); // a fresh copy
    for (String pointer : pointers) {
      if (pointer.isEmpty()) {
        throw new IllegalArgumentException("a NEVER_LOG pointer must not address the document root");
      }
      if (pointer.charAt(0) != '/') {
        throw new IllegalArgumentException("not a JSON Pointer: " + pointer);
      }
      for (String token : pointer.substring(1).split("/", -1)) {
        if (token.equals("-")) {
          throw new IllegalArgumentException("the '-' array token is not allowed: " + pointer);
        }
      }
      for (String other : pointers) {
        if (!other.equals(pointer) && other.startsWith(pointer + "/")) {
          throw new IllegalArgumentException(
              "NEVER_LOG pointers must not overlap: " + pointer + " and " + other);
        }
      }
    }
    // Every pointer must hit a value (a miss is a typo or a renamed field, and the value would
    // stay in clear). Resolve all against the original tree before any replacement.
    for (String pointer : pointers) {
      if (resolve(root, pointer) == null) {
        throw new IllegalArgumentException("NEVER_LOG pointer matches nothing: " + pointer);
      }
    }
    for (String pointer : pointers) {
      redactOne(root, pointer, key);
    }
    return CanonicalJson.of(root);
  }

  private static JsonNode resolve(JsonNode root, String pointer) {
    JsonNode cur = root;
    for (String token : pointer.substring(1).split("/", -1)) {
      cur = cur == null ? null : child(cur, unescape(token));
    }
    return cur;
  }

  private static void redactOne(JsonNode root, String pointer, byte[] key) {
    String[] parts = pointer.substring(1).split("/", -1);
    JsonNode parent = root;
    for (int i = 0; i < parts.length - 1; i++) {
      parent = child(parent, unescape(parts[i]));
    }
    String last = unescape(parts[parts.length - 1]);
    JsonNode original = child(parent, last);
    String mac =
        "hmac-sha256:"
            + HexFormat.of()
                .formatHex(hmac(key, Jcs.canonicalize(original).getBytes(StandardCharsets.UTF_8)));
    ObjectNode marker = BuddyJson.mapper().createObjectNode();
    marker.put("redacted", "NEVER_LOG");
    marker.put("hmac", mac);
    if (parent instanceof ObjectNode o) {
      o.set(last, marker);
    } else if (parent instanceof ArrayNode a) {
      a.set(Integer.parseInt(last), marker);
    }
  }

  private static JsonNode child(JsonNode parent, String token) {
    if (parent instanceof ObjectNode o) {
      return o.get(token);
    }
    if (parent instanceof ArrayNode a && token.matches("0|[1-9][0-9]*")) {
      int idx = Integer.parseInt(token);
      return idx < a.size() ? a.get(idx) : null;
    }
    return null;
  }

  private static String unescape(String token) {
    return token.replace("~1", "/").replace("~0", "~");
  }

  private static byte[] hmac(byte[] key, byte[] data) {
    try {
      Mac m = Mac.getInstance("HmacSHA256");
      m.init(new SecretKeySpec(key, "HmacSHA256"));
      return m.doFinal(data);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 unavailable", e);
    }
  }

  private static void requireDek(byte[] dek) {
    if (dek == null || dek.length != 32) {
      throw new IllegalArgumentException("DEK must be 32 bytes (AES-256)");
    }
  }
}
