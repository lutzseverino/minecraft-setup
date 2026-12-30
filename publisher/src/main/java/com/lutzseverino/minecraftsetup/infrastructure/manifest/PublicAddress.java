package com.lutzseverino.minecraftsetup.infrastructure.manifest;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.regex.Pattern;

// The verdict-changing prefixes from protocol/spec/v1/public-addresses.md.
final class PublicAddress {
  private static final Pattern NUMERIC_LABEL = Pattern.compile("[0-9]+|0x[0-9a-f]+");
  private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}(\\.[0-9]{1,3}){3}");

  private PublicAddress() {}

  static boolean accepts(String host) {
    if (host.startsWith("[")) {
      if (host.contains("%")) {
        return false;
      }
      try {
        // URI.getHost() retains brackets. Only parsed IPv6 literals reach InetAddress,
        // which returns four bytes for IPv4-mapped addresses.
        byte[] address = InetAddress.getByName(host).getAddress();
        return address.length == 4 ? publicIpv4(address) : publicIpv6(address);
      } catch (UnknownHostException exception) {
        return false;
      }
    }

    String name = host.toLowerCase(Locale.ROOT);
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
      if (value > 255 || (octets[i].length() > 1 && octets[i].startsWith("0"))) {
        return false;
      }
      address[i] = (byte) value;
    }
    return publicIpv4(address);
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
