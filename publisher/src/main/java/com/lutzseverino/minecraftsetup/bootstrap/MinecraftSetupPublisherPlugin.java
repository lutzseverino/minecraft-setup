package com.lutzseverino.minecraftsetup.bootstrap;

import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.infrastructure.logging.ChallengeCodeFilter;
import com.lutzseverino.minecraftsetup.platform.bukkit.BukkitSettingsReader;
import com.lutzseverino.minecraftsetup.platform.bukkit.SetupPublisherCommand;
import com.lutzseverino.minecraftsetup.platform.bukkit.SetupPublisherHost;
import java.io.File;
import java.util.Objects;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class MinecraftSetupPublisherPlugin extends JavaPlugin implements SetupPublisherHost {
  private ChallengeCodeFilter codeFilter;
  private volatile PluginRuntime runtime;

  @Override
  public void onEnable() {
    YamlConfiguration config = null;
    try {
      saveDefaultConfig();
      config = PluginRuntime.loadConfig(this);
      codeFilter = ChallengeCodeFilter.install();
      PluginCommand command =
          Objects.requireNonNull(
              getCommand("setuppublisher"), "setuppublisher command is missing from plugin.yml");
      SetupPublisherCommand executor = new SetupPublisherCommand(this);
      command.setExecutor(executor);
      command.setTabCompleter(executor);
      SetupPublisherSettings settings = BukkitSettingsReader.read(config, getDataFolder().toPath());
      if (settings.profileSources().isEmpty()) saveBundledManifestIfMissing();
      runtime = PluginRuntime.start(this, settings, null);
    } catch (Throwable failure) {
      getLogger().severe("Could not start Minecraft Setup Publisher: " + failure.getMessage());
      if (!PluginRuntime.refuseEveryone(this, config))
        getServer().getPluginManager().disablePlugin(this);
    }
  }

  @Override
  public void onDisable() {
    try {
      stopRuntime();
    } finally {
      if (codeFilter != null) {
        codeFilter.close();
        codeFilter = null;
      }
    }
  }

  private void stopRuntime() {
    PluginRuntime active = runtime;
    runtime = null;
    if (active != null) {
      active.close();
    }
  }

  private PluginRuntime runtime() {
    PluginRuntime active = runtime;
    if (active == null) {
      throw new IllegalStateException("Plugin runtime is unavailable");
    }
    return active;
  }

  public SetupPublisherSettings settings() {
    return runtime().settings();
  }

  public ManifestGeneration validateManifest() throws Exception {
    return runtime().validateManifest();
  }

  public ManifestGeneration publishManifest() throws Exception {
    return runtime().publishManifest();
  }

  public ManifestGeneration currentManifest() throws Exception {
    return runtime().currentManifest();
  }

  @Override
  public java.util.logging.Logger logger() {
    return getLogger();
  }

  public synchronized void reloadRuntime() throws Exception {
    runtime = runtime().reload(this);
  }

  private void saveBundledManifestIfMissing() {
    File manifest = new File(getDataFolder(), "manifest.json");
    if (!manifest.exists()) {
      saveResource("manifest.json", false);
    }
  }
}
