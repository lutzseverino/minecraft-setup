package com.lutzseverino.minecraftsetup.application;

import com.lutzseverino.minecraftsetup.domain.ChallengeCode;
import java.util.UUID;

/** Finds whom an invitation code is for. Looking it up neither uses it nor admits the player. */
public interface InvitationLookup {
  UUID invitedPlayer(ChallengeCode code) throws RejectedException;

  final class RejectedException extends Exception {
    private static final long serialVersionUID = 1L;
    private final AttestationError error;

    public RejectedException(AttestationError error) {
      super(error.name());
      this.error = error;
    }

    public AttestationError error() {
      return error;
    }
  }
}
