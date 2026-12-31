package com.lutzseverino.minecraftsetup.platform.bukkit;

import com.lutzseverino.minecraftsetup.application.AttestationError;
import com.lutzseverino.minecraftsetup.application.InvitationLookup;
import com.lutzseverino.minecraftsetup.domain.ChallengeCode;
import java.util.UUID;
import org.bukkit.plugin.PluginManager;

public record AdmissionAdapter(PluginManager manager) implements InvitationLookup {
  @Override
  public UUID invitedPlayer(ChallengeCode code) throws RejectedException {
    var admission = manager.getPlugin("MinecraftAdmission");
    if (admission == null) throw new RejectedException(AttestationError.CHALLENGE_INVALID);
    try {
      if (admission.isEnabled()) {
        var lookup = admission.getClass().getMethod("invitedPlayer", String.class);
        var answer = (String) lookup.invoke(admission, code.value());
        switch (answer) {
          case "unknown" -> throw new RejectedException(AttestationError.CHALLENGE_INVALID);
          case "expired" -> throw new RejectedException(AttestationError.CHALLENGE_EXPIRED);
          default -> {
            return UUID.fromString(answer);
          }
        }
      }
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      // Admission did not start, or its version cannot look up codes.
    }
    throw new RejectedException(AttestationError.ATTESTATION_UNAVAILABLE);
  }
}
