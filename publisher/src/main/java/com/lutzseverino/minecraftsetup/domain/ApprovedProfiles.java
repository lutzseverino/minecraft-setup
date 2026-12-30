package com.lutzseverino.minecraftsetup.domain;

import java.util.Map;

public record ApprovedProfiles(Map<ProfileId, ManifestFingerprint> pairs) {
  public ApprovedProfiles {
    pairs = Map.copyOf(pairs);
  }

  public boolean contains(ProfileId profile, ManifestFingerprint fingerprint) {
    return fingerprint.equals(pairs.get(profile));
  }
}
