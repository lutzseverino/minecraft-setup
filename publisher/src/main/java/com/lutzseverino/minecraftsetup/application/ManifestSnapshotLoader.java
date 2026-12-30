package com.lutzseverino.minecraftsetup.application;

import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;

public interface ManifestSnapshotLoader {
  ManifestGeneration load() throws ManifestUnavailableException;
}
