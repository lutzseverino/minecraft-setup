package com.lutzseverino.minecraftsetup.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record SetupChallenge(
    UUID playerId, ChallengeCode code, ApprovedProfiles approvals, Instant expiresAt) {
  public SetupChallenge {
    Objects.requireNonNull(playerId, "playerId");
    Objects.requireNonNull(code, "code");
    Objects.requireNonNull(approvals, "approvals");
    Objects.requireNonNull(expiresAt, "expiresAt");
  }

  public boolean isExpiredAt(Instant now) {
    return !expiresAt.isAfter(now);
  }
}
