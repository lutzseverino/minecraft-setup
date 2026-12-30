package com.lutzseverino.minecraftsetup.application;

import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;

public interface ManifestPublisher {
  void publish(ManifestGeneration snapshot) throws PublicationException;
}
