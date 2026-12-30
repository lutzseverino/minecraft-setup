package com.lutzseverino.minecraftsetup.domain;

import java.util.HashMap;
import java.util.List;
import java.util.Optional;

public record ManifestGeneration(List<ManifestSnapshot> manifests, Optional<String> index) {
  public ManifestGeneration {
    manifests = List.copyOf(manifests);
  }

  public ManifestGeneration(ManifestSnapshot single) {
    this(List.of(single), Optional.empty());
  }

  public ManifestSnapshot defaultManifest() {
    return manifests.get(0);
  }

  public ApprovedProfiles approvals() {
    var pairs = new HashMap<ProfileId, ManifestFingerprint>();
    for (var manifest : manifests) {
      manifest.profiles().forEach(profile -> pairs.put(profile, manifest.fingerprint()));
    }
    return new ApprovedProfiles(pairs);
  }
}
