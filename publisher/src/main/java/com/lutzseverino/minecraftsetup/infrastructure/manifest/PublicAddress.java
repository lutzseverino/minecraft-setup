package com.lutzseverino.minecraftsetup.infrastructure.manifest;

import com.ibm.icu.text.IDNA;
import com.ibm.icu.util.ICUInputTooLongException;
import java.net.InetAddress;
import java.net.URLDecoder;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

// The verdict-changing prefixes from protocol/spec/v1/public-addresses.md.
final class PublicAddress {
  // URI.getHost() requires a server name, excluding valid URI reg-names.
  // Match the raw authority so escapes cannot introduce credentials or a port.
  private static final Pattern AUTHORITY =
      Pattern.compile("(\\[[0-9a-fA-F:.]+\\]|[^:@\\[\\]]+)(?::([0-9]*))?");
  private static final Pattern FORBIDDEN_DOMAIN =
      Pattern.compile("[\\x00-\\x20\\x7f#%/:<>?@\\[\\\\\\]^|]");
  // Node's URL parser only sends escaped, uppercase or potential ACE names
  // through its 16 KiB domain conversion buffer. Plain ASCII has no DNS cap.
  private static final Pattern NEEDS_CONVERSION = Pattern.compile("[%A-Z]|xn-");
  private static final int MAX_DOMAIN_BYTES = 16 * 1024;
  private static final Pattern LABEL_SEPARATOR = Pattern.compile("[.\\u3002\\uff0e\\uff61]");
  private static final IDNA UTS46 =
      IDNA.getUTS46Instance(
          IDNA.NONTRANSITIONAL_TO_UNICODE | IDNA.CHECK_BIDI | IDNA.CHECK_CONTEXTJ);
  // URL parsing disables DNS length and hyphen checks.
  private static final Set<IDNA.Error> IGNORED_ERRORS =
      Set.of(
          IDNA.Error.EMPTY_LABEL,
          IDNA.Error.DOMAIN_NAME_TOO_LONG,
          IDNA.Error.LABEL_TOO_LONG,
          IDNA.Error.LEADING_HYPHEN,
          IDNA.Error.TRAILING_HYPHEN,
          IDNA.Error.HYPHEN_3_4);
  private static final Pattern NUMERIC_LABEL = Pattern.compile("[0-9]+|0x[0-9a-f]*");
  private static final Pattern IPV4 =
      Pattern.compile("(?:0|[1-9][0-9]{0,2})(?:\\.(?:0|[1-9][0-9]{0,2})){3}");

  private PublicAddress() {}

  static boolean accepts(String authority) {
    if (authority == null) {
      return false;
    }
    var parts = AUTHORITY.matcher(authority);
    if (!parts.matches()) {
      return false;
    }
    String port = parts.group(2);
    if (port != null && !port.isEmpty()) {
      try {
        if (Integer.parseInt(port) > 65535) {
          return false;
        }
      } catch (NumberFormatException overflow) {
        return false;
      }
    }

    String host = parts.group(1);
    if (host.startsWith("[")) {
      // Java permits leading zeros in dotted IPv6 tails. WHATWG does not.
      if (host.contains(".")
          && !IPV4.matcher(host.substring(host.lastIndexOf(':') + 1, host.length() - 1))
              .matches()) {
        return false;
      }
      try {
        // Only bracketed IPv6 literals reach InetAddress (no DNS),
        // which returns four bytes for IPv4-mapped addresses.
        byte[] address = InetAddress.getByName(host).getAddress();
        return address.length == 4 ? publicIpv4(address) : publicIpv6(address);
      } catch (UnknownHostException exception) {
        return false;
      }
    }

    String name = normalizedDomain(host);
    if (name.isEmpty() || FORBIDDEN_DOMAIN.matcher(name).find()) {
      return false;
    }
    if (name.endsWith(".")) {
      name = name.substring(0, name.length() - 1);
    }
    if (!NUMERIC_LABEL.matcher(name.substring(name.lastIndexOf('.') + 1)).matches()) {
      return !name.equals("localhost") && !name.endsWith(".localhost") && !name.endsWith(".local");
    }

    if (!IPV4.matcher(host).matches()) {
      return false;
    }
    byte[] address = new byte[4];
    String[] octets = host.split("\\.");
    for (int i = 0; i < address.length; i++) {
      int value = Integer.parseInt(octets[i]);
      if (value > 255) {
        return false;
      }
      address[i] = (byte) value;
    }
    return publicIpv4(address);
  }

  private static String normalizedDomain(String host) {
    // Preserve literal plus signs. Invalid UTF-8 produces U+FFFD, disallowed by UTS 46.
    String decoded = URLDecoder.decode(host.replace("+", "%2B"), StandardCharsets.UTF_8);
    if (host.length() > MAX_DOMAIN_BYTES
        && NEEDS_CONVERSION.matcher(host).find()
        && decoded.getBytes(StandardCharsets.UTF_8).length > MAX_DOMAIN_BYTES) {
      return "";
    }
    if (decoded.chars().allMatch(c -> c < 128)) {
      return decoded.toLowerCase(Locale.ROOT);
    }
    // Node checks bidi within each label. Only ASCII labels can affect the
    // suffix and IPv4 rules, so we need no Punycode encoding or DNS limits.
    String[] labels = LABEL_SEPARATOR.split(decoded, -1);
    var info = new IDNA.Info();
    var label = new StringBuilder();
    try {
      for (int i = 0; i < labels.length; i++) {
        UTS46.labelToUnicode(labels[i], label, info);
        if (!IGNORED_ERRORS.containsAll(info.getErrors())) {
          return "";
        }
        labels[i] = label.toString();
      }
    } catch (ICUInputTooLongException invalidLabel) {
      return "";
    }
    return String.join(".", labels);
  }

  private static boolean publicIpv4(byte[] address) {
    int first = Byte.toUnsignedInt(address[0]);
    int second = Byte.toUnsignedInt(address[1]);
    int third = Byte.toUnsignedInt(address[2]);
    return switch (first) {
      case 0, 10, 127 -> false;
      case 100 -> second < 64 || second > 127;
      case 169 -> second != 254;
      case 172 -> second < 16 || second > 31;
      case 192 -> {
        if (second == 0 && third == 0) {
          yield address[3] == 9 || address[3] == 10;
        }
        yield second != 168 && !(second == 0 && third == 2) && !(second == 88 && third == 99);
      }
      case 198 -> second != 18 && second != 19 && !(second == 51 && third == 100);
      case 203 -> !(second == 0 && third == 113);
      default -> first < 224;
    };
  }

  private static boolean publicIpv6(byte[] address) {
    ByteBuffer words = ByteBuffer.wrap(address);
    int first = Short.toUnsignedInt(words.getShort(0));
    int second = Short.toUnsignedInt(words.getShort(2));
    if (first == 0x64 && second == 0xff9b) {
      return words.getLong(4) == 0;
    }
    if (first == 0x2001 && second < 0x200) {
      return switch (second) {
        case 1 -> words.getLong(4) == 0 && words.getInt(12) >= 1 && words.getInt(12) <= 3;
        case 3 -> true;
        case 4 -> words.getShort(4) == 0x112;
        default -> second >= 0x20 && second <= 0x3f;
      };
    }
    return first >= 0x2000
        && first <= 0x3fff
        && !(first == 0x2001 && second == 0xdb8)
        && first != 0x2002
        && !(first == 0x3fff && second < 0x1000);
  }
}
