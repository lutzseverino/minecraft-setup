package com.lutzseverino.minecraftsetup.config;

import static org.junit.jupiter.api.Assertions.assertThrows;

import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings.GateSettings;
import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings.HttpSettings;
import com.lutzseverino.minecraftsetup.domain.FailurePolicy;
import com.lutzseverino.minecraftsetup.domain.GateMode;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class GateSettingsTest {
  @Test
  void offlineEnforcementRequiresAuthMeRegardlessOfForwarding() {
    var http = new HttpSettings(true, "127.0.0.1", 8765, true);
    for (boolean forwarded : new boolean[] {true, false}) {
      var ordinary = gate(forwarded, false);
      assertThrows(IllegalArgumentException.class, () -> ordinary.validate(false, http));
      ordinary.validate(true, http);
      var auth = gate(forwarded, true);
      auth.validate(false, http);
      assertThrows(
          IllegalArgumentException.class,
          () -> auth.validate(false, new HttpSettings(false, "127.0.0.1", 8765, true)));
      assertThrows(
          IllegalArgumentException.class,
          () -> auth.validate(false, new HttpSettings(true, "127.0.0.1", 8765, false)));
    }
  }

  private GateSettings gate(boolean forwarded, boolean authMe) {
    return new GateSettings(
        GateMode.ENFORCE,
        forwarded,
        authMe,
        FailurePolicy.ALLOW,
        Duration.ofMinutes(10),
        "minecraftsetup.bypass");
  }
}
