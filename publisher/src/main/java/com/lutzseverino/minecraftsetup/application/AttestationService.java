package com.lutzseverino.minecraftsetup.application;

import com.lutzseverino.minecraftsetup.domain.ApprovedProfiles;
import com.lutzseverino.minecraftsetup.domain.ComplianceRecord;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.SetupChallenge;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public final class AttestationService implements AutoCloseable {
  private final ChallengeRepository challenges;
  private final ComplianceRepository compliance;
  private final ManifestSnapshotProvider manifests;
  private final Clock clock;
  private final InvitationLookup invitations;
  private boolean closed;

  public AttestationService(
      ChallengeRepository challenges,
      ComplianceRepository compliance,
      ManifestSnapshotProvider manifests,
      Clock clock) {
    this(
        challenges,
        compliance,
        manifests,
        clock,
        code -> {
          throw new InvitationLookup.RejectedException(AttestationError.CHALLENGE_INVALID);
        });
  }

  public AttestationService(
      ChallengeRepository challenges,
      ComplianceRepository compliance,
      ManifestSnapshotProvider manifests,
      Clock clock,
      InvitationLookup invitations) {
    this.challenges = Objects.requireNonNull(challenges, "challenges");
    this.compliance = Objects.requireNonNull(compliance, "compliance");
    this.manifests = Objects.requireNonNull(manifests, "manifests");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.invitations = Objects.requireNonNull(invitations, "invitations");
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
    var current = manifest.approvals();
    if (request.challenge().isInvitation()) {
      try {
        // An invitation has no approval snapshot and stays pending until the player joins.
        return save(invitations.invitedPlayer(request.challenge()), current, current, request, now);
      } catch (InvitationLookup.RejectedException rejected) {
        return AttestationResult.rejected(rejected.error());
      }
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
    var result = save(challenge.playerId(), challenge.approvals(), current, request, now);
    if (result.error().isPresent()) challenges.restore(challenge, now);
    return result;
  }

  private AttestationResult save(
      UUID playerId,
      ApprovedProfiles issued,
      ApprovedProfiles current,
      AttestationRequest request,
      Instant now) {
    var fingerprint = request.manifestFingerprint();
    if (!issued.pairs().containsValue(fingerprint) || !current.pairs().containsValue(fingerprint)) {
      return AttestationResult.rejected(AttestationError.FINGERPRINT_MISMATCH);
    }
    if (!issued.contains(request.profileId(), fingerprint)
        || !current.contains(request.profileId(), fingerprint)) {
      return AttestationResult.rejected(AttestationError.PROFILE_INVALID);
    }

    try {
      compliance.save(new ComplianceRecord(playerId, fingerprint, request.profileId(), now));
    } catch (RepositoryException exception) {
      return AttestationResult.rejected(AttestationError.ATTESTATION_UNAVAILABLE);
    }
    return AttestationResult.accepted(fingerprint);
  }
}
