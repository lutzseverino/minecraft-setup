package com.lutzseverino.minecraftadmission.domain;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.HexFormat;

public final class Code {
  private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
  private static final SecureRandom RANDOM = new SecureRandom();
  private final String value;

  private Code(String value) {
    this.value = value;
  }

  public static Code generate() {
    var result = new StringBuilder();
    for (int i = 0; i < 20; i++) result.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
    return new Code(result.toString());
  }

  public String display() {
    return value.replaceAll("(.{5})(?!$)", "$1-");
  }

  public String digest() {
    return digest(value);
  }

  public static String digest(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new AssertionError(impossible);
    }
  }

  public static boolean matches(String digest, String input) {
    if (input == null) return false;
    var normalized = input.replace(" ", "").replace("-", "");
    if (!normalized.matches("[a-zA-Z0-9]{20}")) return false;
    var canonical =
        normalized
            .toUpperCase(java.util.Locale.ROOT)
            .replace('O', '0')
            .replace('I', '1')
            .replace('L', '1');
    return MessageDigest.isEqual(
        HexFormat.of().parseHex(digest), HexFormat.of().parseHex(digest(canonical)));
  }
}
