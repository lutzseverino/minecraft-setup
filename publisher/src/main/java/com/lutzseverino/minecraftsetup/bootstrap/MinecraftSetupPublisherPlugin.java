package com.lutzseverino.minecraftsetup.bootstrap;

import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.infrastructure.manifest.CachedManifestSnapshotProvider;
import com.lutzseverino.minecraftsetup.platform.bukkit.BukkitSettingsReader;
import com.lutzseverino.minecraftsetup.platform.bukkit.SetupPublisherCommand;
import com.lutzseverino.minecraftsetup.platform.bukkit.SetupPublisherHost;
import java.io.File;
import java.util.Objects;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class MinecraftSetupPublisherPlugin extends JavaPlugin implements SetupPublisherHost {
  private final CachedManifestSnapshotProvider manifests = new CachedManifestSnapshotProvider();
  private volatile PluginRuntime runtime;

  @Override
  public void onEnable() {
    saveDefaultConfig();
    try {
      runtime = buildRuntime();
    } catch (Exception exception) {
      getLogger().severe("Could not start Minecraft Setup Publisher: " + exception.getMessage());
      getServer().getPluginManager().disablePlugin(this);
      return;
    }

    PluginCommand command =
        Objects.requireNonNull(
            getCommand("setuppublisher"), "setuppublisher command is missing from plugin.yml");
    SetupPublisherCommand executor = new SetupPublisherCommand(this);
    command.setExecutor(executor);
    command.setTabCompleter(executor);
  }

  @Override
  public void onDisable() {
    stopRuntime();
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
    reloadConfig();
    try {
      runtime = buildRuntime();
    } catch (Exception exception) {
      if (runtime == null) getServer().getPluginManager().disablePlugin(this);
      throw exception;
    }
  }

  private PluginRuntime buildRuntime() throws Exception {
    SetupPublisherSettings settings =
        BukkitSettingsReader.read(getConfig(), getDataFolder().toPath());
    if (settings.profileSources().isEmpty()) saveBundledManifestIfMissing();
    return PluginRuntime.start(this, settings, manifests, this::stopRuntime);
  }

  private void saveBundledManifestIfMissing() {
    File manifest = new File(getDataFolder(), "manifest.json");
    if (!manifest.exists()) {
      saveResource("manifest.json", false);
    }
  }
}
