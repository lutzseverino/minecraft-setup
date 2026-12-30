package com.lutzseverino.minecraftsetup.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SetupCompliancePolicyTest {
  private static final ManifestFingerprint CURRENT = fingerprint('a');
  private static final ManifestFingerprint OLD = fingerprint('b');
  private static final ApprovedProfiles APPROVED =
      new ApprovedProfiles(Map.of(new ProfileId("standard"), CURRENT));

  @Test
  void enforcementRequiresMissingOrOutdatedPlayersToSetUp() {
    SetupCompliancePolicy policy = new SetupCompliancePolicy(GateMode.ENFORCE, FailurePolicy.ALLOW);

    assertEquals(GateOutcome.DENY_SETUP_REQUIRED, policy.decide(false, Optional.empty(), APPROVED));
    assertEquals(
        GateOutcome.DENY_SETUP_OUTDATED, policy.decide(false, Optional.of(record(OLD)), APPROVED));
    assertEquals(
        GateOutcome.ALLOW_CURRENT, policy.decide(false, Optional.of(record(CURRENT)), APPROVED));
  }

  @Test
  void unavailableStateIsRefusedWhileEnforcingWhateverTheFailurePolicy() {
    for (var failurePolicy : FailurePolicy.values()) {
      var enforce = new SetupCompliancePolicy(GateMode.ENFORCE, failurePolicy);
      assertEquals(GateOutcome.DENY_FAILURE, enforce.decideUnavailable(false));
      assertEquals(GateOutcome.ALLOW_BYPASS, enforce.decideUnavailable(true));
      var off = new SetupCompliancePolicy(GateMode.OFF, failurePolicy);
      assertEquals(GateOutcome.ALLOW_OFF, off.decideUnavailable(false));
    }
    assertEquals(
        GateOutcome.ALLOW_FAILURE,
        new SetupCompliancePolicy(GateMode.ADVISORY, FailurePolicy.ALLOW).decideUnavailable(false));
    assertEquals(
        GateOutcome.DENY_FAILURE,
        new SetupCompliancePolicy(GateMode.ADVISORY, FailurePolicy.DENY).decideUnavailable(false));
  }

  @Test
  void advisoryModeDistinguishesFirstSetupFromAnUpdate() {
    SetupCompliancePolicy policy =
        new SetupCompliancePolicy(GateMode.ADVISORY, FailurePolicy.ALLOW);

    assertEquals(
        GateOutcome.ALLOW_ADVISORY_REQUIRED, policy.decide(false, Optional.empty(), APPROVED));
    assertEquals(
        GateOutcome.ALLOW_ADVISORY_OUTDATED,
        policy.decide(false, Optional.of(record(OLD)), APPROVED));
  }

  private static ComplianceRecord record(ManifestFingerprint fingerprint) {
    return new ComplianceRecord(
        UUID.randomUUID(), fingerprint, new ProfileId("standard"), Instant.EPOCH);
  }

  private static ManifestFingerprint fingerprint(char character) {
    return new ManifestFingerprint("msm-v1-sha256:" + String.valueOf(character).repeat(64));
  }
}
