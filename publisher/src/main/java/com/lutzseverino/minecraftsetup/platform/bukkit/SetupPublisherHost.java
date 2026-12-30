package com.lutzseverino.minecraftsetup.platform.bukkit;

import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import java.util.logging.Logger;

public interface SetupPublisherHost {
  SetupPublisherSettings settings();

  ManifestGeneration validateManifest() throws Exception;

  ManifestGeneration publishManifest() throws Exception;

  ManifestGeneration currentManifest() throws Exception;

  void reloadRuntime() throws Exception;

  Logger logger();
}
