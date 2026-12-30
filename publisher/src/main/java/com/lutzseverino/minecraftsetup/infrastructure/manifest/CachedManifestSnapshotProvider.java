package com.lutzseverino.minecraftsetup.infrastructure.manifest;

import com.lutzseverino.minecraftsetup.application.ManifestSnapshotRegistry;
import com.lutzseverino.minecraftsetup.application.ManifestUnavailableException;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.ManifestSnapshot;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class CachedManifestSnapshotProvider implements ManifestSnapshotRegistry {
  private final Map<String, ManifestSnapshot> documents = new HashMap<>();
  private ManifestGeneration current;

  @Override
  public synchronized void activate(ManifestGeneration generation) {
    if (generation.index().isPresent()) {
      for (var manifest : generation.manifests()) {
        documents.putIfAbsent(manifest.fingerprint().documentPath(), manifest);
      }
    }
    current = generation;
  }

  @Override
  public synchronized Optional<ManifestSnapshot> document(String path) {
    return Optional.ofNullable(documents.get(path));
  }

  @Override
  public synchronized ManifestGeneration current() throws ManifestUnavailableException {
    if (current == null) {
      throw new ManifestUnavailableException("No valid manifest is loaded");
    }
    return current;
  }
}
