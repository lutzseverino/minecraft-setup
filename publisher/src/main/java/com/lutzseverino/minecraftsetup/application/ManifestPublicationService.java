package com.lutzseverino.minecraftsetup.application;

import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import java.util.Objects;

public final class ManifestPublicationService {
  private final ManifestSnapshotLoader loader;
  private final ManifestSnapshotRegistry registry;
  private final ManifestPublisher publisher;

  public ManifestPublicationService(
      ManifestSnapshotLoader loader,
      ManifestSnapshotRegistry registry,
      ManifestPublisher publisher) {
    this.loader = Objects.requireNonNull(loader, "loader");
    this.registry = Objects.requireNonNull(registry, "registry");
    this.publisher = Objects.requireNonNull(publisher, "publisher");
  }

  public ManifestGeneration validate() throws ManifestUnavailableException {
    return loader.load();
  }

  public ManifestGeneration publish() throws ManifestUnavailableException, PublicationException {
    ManifestGeneration snapshot = loader.load();
    synchronized (registry) {
      publisher.publish(snapshot);
      registry.activate(snapshot);
    }
    return snapshot;
  }

  public ManifestGeneration activateWithoutPublishing() throws ManifestUnavailableException {
    ManifestGeneration snapshot = loader.load();
    synchronized (registry) {
      registry.activate(snapshot);
    }
    return snapshot;
  }
}
