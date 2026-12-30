package com.lutzseverino.minecraftadmission;

import static org.junit.jupiter.api.Assertions.*;

import com.lutzseverino.minecraftadmission.domain.Code;
import org.junit.jupiter.api.Test;

class CodeTest {
  @Test
  void readsGroupedCodeWithoutAmbiguousLetters() {
    var code = Code.generate();
    assertTrue(code.display().matches("([0-9A-HJKMNP-TV-Z]{5}-){3}[0-9A-HJKMNP-TV-Z]{5}"));
    assertTrue(
        Code.matches(
            code.digest(), code.display().toLowerCase(java.util.Locale.ROOT).replace("-", " ")));
    assertTrue(Code.matches(Code.digest("00111".repeat(4)), "oO-iLl ".repeat(4)));
    assertFalse(Code.matches(code.digest(), "wrong"));
    assertFalse(code.toString().contains(code.display()));
  }
}
