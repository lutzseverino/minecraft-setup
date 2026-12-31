package com.lutzseverino.minecraftsetup.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lutzseverino.minecraftsetup.domain.ApprovedProfiles;
import com.lutzseverino.minecraftsetup.domain.ChallengeCode;
import com.lutzseverino.minecraftsetup.domain.ComplianceRecord;
import com.lutzseverino.minecraftsetup.domain.ManifestFingerprint;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.ManifestSnapshot;
import com.lutzseverino.minecraftsetup.domain.ProfileId;
import com.lutzseverino.minecraftsetup.domain.SetupChallenge;
import com.lutzseverino.minecraftsetup.infrastructure.persistence.InMemoryChallengeRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AttestationServiceTest {
  private static final Instant NOW = Instant.parse("2026-07-10T00:00:00Z");
  private static final ManifestFingerprint FINGERPRINT = fingerprint('a');
  private static final ProfileId PROFILE = new ProfileId("standard");

  @Test
  void recordsExactComplianceAndConsumesTheChallengeOnce() {
    InMemoryChallengeRepository challenges = challenges();
    MemoryComplianceRepository compliance = new MemoryComplianceRepository(false);
    UUID playerId = UUID.randomUUID();
    ChallengeCode code = new ChallengeCode("0123456789ABCDEF");
    challenges.saveReplacingPlayerChallenge(
        new SetupChallenge(playerId, code, approved(), NOW.plusSeconds(600)));
    AttestationService service = service(challenges, compliance);
    AttestationRequest request = request(code, FINGERPRINT, PROFILE);

    AttestationResult first = service.redeem(request);
    AttestationResult second = service.redeem(request);

    assertEquals(FINGERPRINT, first.acceptedFingerprint().orElseThrow());
    assertEquals(AttestationError.CHALLENGE_INVALID, second.error().orElseThrow());
    assertTrue(compliance.find(playerId).orElseThrow().matches(approved()));
  }

  @Test
  void setupChangeDoesNotConsumeOrRecordTheChallenge() {
    InMemoryChallengeRepository challenges = challenges();
    MemoryComplianceRepository compliance = new MemoryComplianceRepository(false);
    UUID playerId = UUID.randomUUID();
    ChallengeCode code = new ChallengeCode("0123456789ABCDEF");
    challenges.saveReplacingPlayerChallenge(
        new SetupChallenge(playerId, code, approved(), NOW.plusSeconds(600)));

    AttestationResult result =
        service(challenges, compliance).redeem(request(code, fingerprint('b'), PROFILE));

    assertEquals(AttestationError.FINGERPRINT_MISMATCH, result.error().orElseThrow());
    assertTrue(compliance.find(playerId).isEmpty());
    assertTrue(challenges.contains(code));
  }

  @Test
  void storageFailureRestoresTheReservedChallengeForRetry() {
    InMemoryChallengeRepository challenges = challenges();
    MemoryComplianceRepository compliance = new MemoryComplianceRepository(true);
    ChallengeCode code = new ChallengeCode("0123456789ABCDEF");
    challenges.saveReplacingPlayerChallenge(
        new SetupChallenge(UUID.randomUUID(), code, approved(), NOW.plusSeconds(600)));

    AttestationResult result =
        service(challenges, compliance).redeem(request(code, FINGERPRINT, PROFILE));

    assertEquals(AttestationError.ATTESTATION_UNAVAILABLE, result.error().orElseThrow());
    assertTrue(challenges.contains(code));
  }

  @Test
  void queuedRequestsCannotWriteThroughAnOldRuntimeAfterReload() {
    var challenges = challenges();
    var compliance = new MemoryComplianceRepository(false);
    var player = UUID.randomUUID();
    var code = new ChallengeCode("0123456789ABCDEF");
    challenges.saveReplacingPlayerChallenge(
        new SetupChallenge(player, code, approved(), NOW.plusSeconds(600)));
    var service = service(challenges, compliance);
    service.close();
    assertEquals(
        AttestationError.ATTESTATION_UNAVAILABLE,
        service.redeem(request(code, FINGERPRINT, PROFILE)).error().orElseThrow());
    assertTrue(compliance.find(player).isEmpty());
  }

  private static final ChallengeCode INVITATION = new ChallengeCode("01234-56789-abcde-fghjk");

  private static AttestationService inviting(
      MemoryComplianceRepository compliance, InvitationLookup invitations) {
    ManifestSnapshot snapshot = new ManifestSnapshot(FINGERPRINT, Set.of(PROFILE), "{}".getBytes());
    return new AttestationService(
        challenges(),
        compliance,
        () -> new ManifestGeneration(snapshot),
        Clock.fixed(NOW, ZoneOffset.UTC),
        invitations);
  }

  @Test
  void invitationCodeRecordsComplianceForTheInvitedPlayerEveryTime() {
    var compliance = new MemoryComplianceRepository(false);
    UUID invited = UUID.randomUUID();
    var service =
        inviting(
            compliance,
            code -> {
              assertEquals("0123456789ABCDEFGHJK", code.value());
              return invited;
            });
    for (int attempt = 0; attempt < 2; attempt++) {
      var result = service.redeem(request(INVITATION, FINGERPRINT, PROFILE));
      assertEquals(FINGERPRINT, result.acceptedFingerprint().orElseThrow());
      assertEquals(
          new ComplianceRecord(invited, FINGERPRINT, PROFILE, NOW),
          compliance.records.remove(invited));
    }
  }

  @Test
  void invitationCodeNeedsACurrentPairAndSafeStorage() {
    UUID invited = UUID.randomUUID();
    var compliance = new MemoryComplianceRepository(false);
    var service = inviting(compliance, code -> invited);
    assertEquals(
        AttestationError.FINGERPRINT_MISMATCH,
        service.redeem(request(INVITATION, fingerprint('b'), PROFILE)).error().orElseThrow());
    assertEquals(
        AttestationError.PROFILE_INVALID,
        service
            .redeem(request(INVITATION, FINGERPRINT, new ProfileId("other")))
            .error()
            .orElseThrow());
    assertTrue(compliance.records.isEmpty());
    assertEquals(
        AttestationError.ATTESTATION_UNAVAILABLE,
        inviting(new MemoryComplianceRepository(true), code -> invited)
            .redeem(request(INVITATION, FINGERPRINT, PROFILE))
            .error()
            .orElseThrow());
  }

  @Test
  void rejectedInvitationCodeRecordsNothing() {
    for (var error :
        Set.of(
            AttestationError.CHALLENGE_INVALID,
            AttestationError.CHALLENGE_EXPIRED,
            AttestationError.ATTESTATION_UNAVAILABLE)) {
      var compliance = new MemoryComplianceRepository(false);
      var service =
          inviting(
              compliance,
              code -> {
                throw new InvitationLookup.RejectedException(error);
              });
      assertEquals(
          error, service.redeem(request(INVITATION, FINGERPRINT, PROFILE)).error().orElseThrow());
      assertTrue(compliance.records.isEmpty());
    }
  }

  private static ApprovedProfiles approved() {
    return new ApprovedProfiles(Map.of(PROFILE, FINGERPRINT));
  }

  private static AttestationService service(
      InMemoryChallengeRepository challenges, MemoryComplianceRepository compliance) {
    ManifestSnapshot snapshot = new ManifestSnapshot(FINGERPRINT, Set.of(PROFILE), "{}".getBytes());
    return new AttestationService(
        challenges,
        compliance,
        () -> new ManifestGeneration(snapshot),
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static InMemoryChallengeRepository challenges() {
    return new InMemoryChallengeRepository(Clock.fixed(NOW, ZoneOffset.UTC), 100);
  }

  private static AttestationRequest request(
      ChallengeCode code, ManifestFingerprint fingerprint, ProfileId profile) {
    return new AttestationRequest(1, code, fingerprint, profile, "test-client", "0.1.0");
  }

  private static ManifestFingerprint fingerprint(char character) {
    return new ManifestFingerprint("msm-v1-sha256:" + String.valueOf(character).repeat(64));
  }

  private static final class MemoryComplianceRepository implements ComplianceRepository {
    private final Map<UUID, ComplianceRecord> records = new HashMap<>();
    private final boolean failWrites;

    private MemoryComplianceRepository(boolean failWrites) {
      this.failWrites = failWrites;
    }

    @Override
    public Optional<ComplianceRecord> find(UUID playerId) {
      return Optional.ofNullable(records.get(playerId));
    }

    @Override
    public void save(ComplianceRecord record) throws RepositoryException {
      if (failWrites) {
        throw new RepositoryException("failed", new java.io.IOException("disk"));
      }
      records.put(record.playerId(), record);
    }
  }
}
