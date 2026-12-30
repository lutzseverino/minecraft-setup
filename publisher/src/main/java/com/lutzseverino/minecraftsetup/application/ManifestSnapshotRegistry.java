package com.lutzseverino.minecraftsetup.application;

import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;

public interface ManifestSnapshotRegistry extends ManifestSnapshotProvider {
  void activate(ManifestGeneration snapshot);
}
