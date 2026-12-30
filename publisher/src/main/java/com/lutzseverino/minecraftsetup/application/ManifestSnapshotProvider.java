package com.lutzseverino.minecraftsetup.application;

import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.ManifestSnapshot;
import java.util.Optional;

/** Shared monitor for activation, login decisions and redemption through durable save. */
public interface ManifestSnapshotProvider {
  ManifestGeneration current() throws ManifestUnavailableException;

  default Optional<ManifestSnapshot> document(String path) {
    return Optional.empty();
  }
}
