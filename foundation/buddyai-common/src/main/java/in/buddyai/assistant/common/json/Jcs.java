package in.buddyai.assistant.common.json;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * RFC 8785 JSON Canonicalization Scheme, implemented in-house (contracts-spec section 1).
 *
 * <p>Input is parsed with a strict parser that rejects duplicate keys, lone surrogates, trailing
 * garbage and integer literals beyond +-(2^53-1) (I-JSON guard).
 */
public final class Jcs {
  private static final BigInteger MAX_SAFE = BigInteger.valueOf((1L << 53) - 1);
  private static final int MAX_DEPTH = 256;

  private Jcs() {}

  /** Parses and canonicalizes; throws {@link JcsException} on any violation. */
  public static String canonicalize(String json) {
    Objects.requireNonNull(json, "json");
    return new Parser(json).parseDocument();
  }

  public static String canonicalize(JsonNode node) {
    Objects.requireNonNull(node, "node");
    try {
      return canonicalize(BuddyJson.mapper().writeValueAsString(node));
    } catch (JacksonException e) {
      throw new JcsException("cannot serialize JSON tree: " + e.getOriginalMessage(), e);
    }
  }

  public static byte[] canonicalUtf8(String json) {
    return canonicalize(json).getBytes(StandardCharsets.UTF_8);
  }

  // ---------------------------------------------------------------- number formatting (ES6)

  /** ES6 Number.prototype.toString for a finite double. */
  static String formatDouble(double d) {
    if (Double.isNaN(d) || Double.isInfinite(d)) {
      throw new JcsException("non-finite number");
    }
    if (d == 0.0) {
      return "0";
    }
    boolean negative = d < 0;
    double abs = Math.abs(d);
    // Decompose Double.toString (shortest round-trip digits, JDK >= 19) into digits and exponent.
    String s = Double.toString(abs);
    int ePos = s.indexOf('E');
    int exp10 = 0;
    String mant = s;
    if (ePos >= 0) {
      exp10 = Integer.parseInt(s.substring(ePos + 1));
      mant = s.substring(0, ePos);
    }
    int dot = mant.indexOf('.');
    String intPart = dot < 0 ? mant : mant.substring(0, dot);
    String fracPart = dot < 0 ? "" : mant.substring(dot + 1);
    String all = intPart + fracPart;
    int pointPos = intPart.length() + exp10; // value = 0.<all> * 10^pointPos after stripping zeros
    int lead = 0;
    while (lead < all.length() - 1 && all.charAt(lead) == '0') {
      lead++;
    }
    all = all.substring(lead);
    pointPos -= lead;
    int end = all.length();
    while (end > 1 && all.charAt(end - 1) == '0') {
      end--;
    }
    all = all.substring(0, end);

    // Java renders at least two digits (4.9E-324); ES6 wants the shortest, so try one digit.
    if (all.length() == 2) {
      int first = all.charAt(0) - '0';
      boolean roundUp = all.charAt(1) >= '5'; // closest one-digit candidate first (ES6 rule)
      for (int cand : roundUp ? new int[] {first + 1, first} : new int[] {first, first + 1}) {
        String digits = cand == 10 ? "1" : Integer.toString(cand);
        int n = cand == 10 ? pointPos + 1 : pointPos;
        double back = Double.parseDouble("0." + digits + "E" + n);
        if (back == abs) {
          all = digits;
          pointPos = n;
          break;
        }
      }
    }

    int k = all.length();
    int n = pointPos;
    StringBuilder sb = new StringBuilder();
    if (negative) {
      sb.append('-');
    }
    if (k <= n && n <= 21) {
      sb.append(all);
      sb.append("0".repeat(n - k));
    } else if (0 < n && n <= 21) {
      sb.append(all, 0, n).append('.').append(all, n, k);
    } else if (-6 < n && n <= 0) {
      sb.append("0.").append("0".repeat(-n)).append(all);
    } else {
      int e = n - 1;
      sb.append(all.charAt(0));
      if (k > 1) {
        sb.append('.').append(all, 1, k);
      }
      sb.append('e').append(e < 0 ? '-' : '+').append(Math.abs(e));
    }
    return sb.toString();
  }

  // ---------------------------------------------------------------- string escaping

  static void writeString(StringBuilder out, String s) {
    out.append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\b' -> out.append("\\b");
        case '\t' -> out.append("\\t");
        case '\n' -> out.append("\\n");
        case '\f' -> out.append("\\f");
        case '\r' -> out.append("\\r");
        default -> {
          if (c < 0x20) {
            out.append("\\u00");
            out.append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 0xf, 16));
          } else {
            out.append(c);
          }
        }
      }
    }
    out.append('"');
  }

  // ---------------------------------------------------------------- parser

  private static final class Parser {
    private final String in;
    private int pos;

    Parser(String in) {
      this.in = in;
    }

    String parseDocument() {
      skipWs();
      StringBuilder out = new StringBuilder(in.length());
      parseValue(out, 0);
      skipWs();
      if (pos != in.length()) {
        throw error("trailing content");
      }
      return out.toString();
    }

    private JcsException error(String msg) {
      return new JcsException(msg + " at offset " + pos);
    }

    private void skipWs() {
      while (pos < in.length()) {
        char c = in.charAt(pos);
        if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
          pos++;
        } else {
          break;
        }
      }
    }

    private void parseValue(StringBuilder out, int depth) {
      if (depth > MAX_DEPTH) {
        throw error("nesting too deep");
      }
      if (pos >= in.length()) {
        throw error("unexpected end of input");
      }
      char c = in.charAt(pos);
      switch (c) {
        case '{' -> parseObject(out, depth);
        case '[' -> parseArray(out, depth);
        case '"' -> writeString(out, parseString());
        case 't' -> literal(out, "true");
        case 'f' -> literal(out, "false");
        case 'n' -> literal(out, "null");
        default -> {
          if (c == '-' || (c >= '0' && c <= '9')) {
            out.append(parseNumber());
          } else {
            throw error("unexpected character");
          }
        }
      }
    }

    private void literal(StringBuilder out, String lit) {
      if (!in.startsWith(lit, pos)) {
        throw error("invalid literal");
      }
      pos += lit.length();
      out.append(lit);
    }

    private void parseArray(StringBuilder out, int depth) {
      pos++; // [
      out.append('[');
      skipWs();
      if (peek() == ']') {
        pos++;
        out.append(']');
        return;
      }
      while (true) {
        skipWs();
        parseValue(out, depth + 1);
        skipWs();
        char c = next();
        if (c == ',') {
          out.append(',');
        } else if (c == ']') {
          out.append(']');
          return;
        } else {
          pos--;
          throw error("expected ',' or ']'");
        }
      }
    }

    private void parseObject(StringBuilder out, int depth) {
      pos++; // {
      Map<String, String> members = new TreeMap<>(); // String.compareTo == UTF-16 code unit order
      skipWs();
      if (peek() == '}') {
        pos++;
        out.append("{}");
        return;
      }
      while (true) {
        skipWs();
        if (peek() != '"') {
          throw error("expected object key");
        }
        String key = parseString();
        skipWs();
        if (next() != ':') {
          pos--;
          throw error("expected ':'");
        }
        skipWs();
        StringBuilder value = new StringBuilder();
        parseValue(value, depth + 1);
        if (members.put(key, value.toString()) != null) {
          throw new JcsException("duplicate key: " + key);
        }
        skipWs();
        char c = next();
        if (c == '}') {
          break;
        } else if (c != ',') {
          pos--;
          throw error("expected ',' or '}'");
        }
      }
      out.append('{');
      boolean first = true;
      for (Map.Entry<String, String> e : members.entrySet()) {
        if (!first) {
          out.append(',');
        }
        first = false;
        writeString(out, e.getKey());
        out.append(':').append(e.getValue());
      }
      out.append('}');
    }

    private char peek() {
      if (pos >= in.length()) {
        throw error("unexpected end of input");
      }
      return in.charAt(pos);
    }

    private char next() {
      char c = peek();
      pos++;
      return c;
    }

    private String parseString() {
      pos++; // opening quote
      StringBuilder sb = new StringBuilder();
      while (true) {
        char c = next();
        if (c == '"') {
          break;
        }
        if (c < 0x20) {
          pos--;
          throw error("unescaped control character in string");
        }
        if (c == '\\') {
          char e = next();
          switch (e) {
            case '"' -> sb.append('"');
            case '\\' -> sb.append('\\');
            case '/' -> sb.append('/');
            case 'b' -> sb.append('\b');
            case 'f' -> sb.append('\f');
            case 'n' -> sb.append('\n');
            case 'r' -> sb.append('\r');
            case 't' -> sb.append('\t');
            case 'u' -> {
              int v = 0;
              for (int i = 0; i < 4; i++) {
                int d = Character.digit(next(), 16);
                if (d < 0) {
                  pos--;
                  throw error("invalid \\u escape");
                }
                v = (v << 4) | d;
              }
              sb.append((char) v);
            }
            default -> {
              pos--;
              throw error("invalid escape");
            }
          }
        } else {
          sb.append(c);
        }
      }
      // Reject lone surrogates (whether escaped or raw).
      for (int i = 0; i < sb.length(); i++) {
        char c = sb.charAt(i);
        if (Character.isHighSurrogate(c)) {
          if (i + 1 < sb.length() && Character.isLowSurrogate(sb.charAt(i + 1))) {
            i++;
          } else {
            throw new JcsException("lone surrogate in string");
          }
        } else if (Character.isLowSurrogate(c)) {
          throw new JcsException("lone surrogate in string");
        }
      }
      return sb.toString();
    }

    private String parseNumber() {
      int start = pos;
      if (in.charAt(pos) == '-') {
        pos++;
      }
      if (pos >= in.length()) {
        throw error("invalid number");
      }
      if (in.charAt(pos) == '0') {
        pos++;
      } else if (in.charAt(pos) >= '1' && in.charAt(pos) <= '9') {
        digits();
      } else {
        throw error("invalid number");
      }
      boolean integral = true;
      if (pos < in.length() && in.charAt(pos) == '.') {
        integral = false;
        pos++;
        if (digits() == 0) {
          throw error("invalid number fraction");
        }
      }
      if (pos < in.length() && (in.charAt(pos) == 'e' || in.charAt(pos) == 'E')) {
        integral = false;
        pos++;
        if (pos < in.length() && (in.charAt(pos) == '+' || in.charAt(pos) == '-')) {
          pos++;
        }
        if (digits() == 0) {
          throw error("invalid number exponent");
        }
      }
      String text = in.substring(start, pos);
      if (integral) {
        BigInteger bi = new BigInteger(text);
        if (bi.abs().compareTo(MAX_SAFE) > 0) {
          throw new JcsException("integer exceeds +-(2^53-1): " + text);
        }
        return bi.toString(); // "-0" parses to 0
      }
      double d = Double.parseDouble(text);
      if (Double.isInfinite(d)) {
        throw new JcsException("number out of IEEE-754 range: " + text);
      }
      return formatDouble(d);
    }

    private int digits() {
      int n = 0;
      while (pos < in.length() && in.charAt(pos) >= '0' && in.charAt(pos) <= '9') {
        pos++;
        n++;
      }
      return n;
    }
  }
}
