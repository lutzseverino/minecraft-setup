package com.lutzseverino.minecraftsetup.application;

import com.lutzseverino.minecraftsetup.domain.ComplianceRecord;
import com.lutzseverino.minecraftsetup.domain.GateOutcome;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.SetupChallenge;
import com.lutzseverino.minecraftsetup.domain.SetupCompliancePolicy;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class LoginGateService {
  private final SetupCompliancePolicy policy;
  private final ManifestSnapshotProvider manifests;
  private final ComplianceRepository compliance;
  private final ChallengeIssuer challenges;

  public LoginGateService(
      SetupCompliancePolicy policy,
      ManifestSnapshotProvider manifests,
      ComplianceRepository compliance,
      ChallengeIssuer challenges) {
    this.policy = Objects.requireNonNull(policy, "policy");
    this.manifests = Objects.requireNonNull(manifests, "manifests");
    this.compliance = Objects.requireNonNull(compliance, "compliance");
    this.challenges = Objects.requireNonNull(challenges, "challenges");
  }

  public LoginGateDecision decide(UUID playerId, boolean bypass) {
    synchronized (manifests) {
      return decideLocked(playerId, bypass);
    }
  }

  private LoginGateDecision decideLocked(UUID playerId, boolean bypass) {
    ManifestGeneration manifest;
    Optional<ComplianceRecord> record;
    try {
      manifest = manifests.current();
      record = compliance.find(playerId);
    } catch (ManifestUnavailableException | RepositoryException exception) {
      GateOutcome outcome = policy.decideUnavailable(bypass);
      return outcome.denied()
          ? LoginGateDecision.denied(outcome, Optional.empty())
          : LoginGateDecision.allowed(outcome);
    }

    var approvals = manifest.approvals();
    GateOutcome outcome = policy.decide(bypass, record, approvals);
    if (!outcome.needsSetup()) {
      return LoginGateDecision.allowed(outcome);
    }
    SetupChallenge challenge = challenges.issue(playerId, approvals);
    return outcome.denied()
        ? LoginGateDecision.denied(outcome, Optional.of(challenge.code()))
        : LoginGateDecision.advisory(outcome, challenge.code());
  }
}
