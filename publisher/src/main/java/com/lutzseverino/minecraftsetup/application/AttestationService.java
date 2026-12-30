package com.lutzseverino.minecraftsetup.application;

import com.lutzseverino.minecraftsetup.domain.ComplianceRecord;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.SetupChallenge;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public final class AttestationService implements AutoCloseable {
  private final ChallengeRepository challenges;
  private final ComplianceRepository compliance;
  private final ManifestSnapshotProvider manifests;
  private final Clock clock;
  private boolean closed;

  public AttestationService(
      ChallengeRepository challenges,
      ComplianceRepository compliance,
      ManifestSnapshotProvider manifests,
      Clock clock) {
    this.challenges = Objects.requireNonNull(challenges, "challenges");
    this.compliance = Objects.requireNonNull(compliance, "compliance");
    this.manifests = Objects.requireNonNull(manifests, "manifests");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  // Drain a pending save before reload reopens compliance.json.
  @Override
  public void close() {
    synchronized (manifests) {
      closed = true;
    }
  }

  public AttestationResult redeem(AttestationRequest request) {
    synchronized (manifests) {
      if (closed) return AttestationResult.rejected(AttestationError.ATTESTATION_UNAVAILABLE);
      return commit(request);
    }
  }

  private AttestationResult commit(AttestationRequest request) {
    Instant now = clock.instant();
    ManifestGeneration manifest;
    try {
      manifest = manifests.current();
    } catch (ManifestUnavailableException exception) {
      return AttestationResult.rejected(AttestationError.ATTESTATION_UNAVAILABLE);
    }
    ChallengeReservation reservation = challenges.reserve(request.challenge(), now);
    if (reservation.status() != ChallengeReservationStatus.RESERVED) {
      return AttestationResult.rejected(
          switch (reservation.status()) {
            case INVALID -> AttestationError.CHALLENGE_INVALID;
            case EXPIRED -> AttestationError.CHALLENGE_EXPIRED;
            case RESERVED -> throw new IllegalStateException("Reserved challenge is missing");
          });
    }
    SetupChallenge challenge = reservation.challenge().orElseThrow();

    var issued = challenge.approvals();
    var current = manifest.approvals();
    var fingerprint = request.manifestFingerprint();
    if (!issued.pairs().containsValue(fingerprint) || !current.pairs().containsValue(fingerprint)) {
      challenges.restore(challenge, now);
      return AttestationResult.rejected(AttestationError.FINGERPRINT_MISMATCH);
    }
    if (!issued.contains(request.profileId(), fingerprint)
        || !current.contains(request.profileId(), fingerprint)) {
      challenges.restore(challenge, now);
      return AttestationResult.rejected(AttestationError.PROFILE_INVALID);
    }

    try {
      compliance.save(
          new ComplianceRecord(
              challenge.playerId(), request.manifestFingerprint(), request.profileId(), now));
    } catch (RepositoryException exception) {
      challenges.restore(challenge, now);
      return AttestationResult.rejected(AttestationError.ATTESTATION_UNAVAILABLE);
    }
    return AttestationResult.accepted(request.manifestFingerprint());
  }
}
