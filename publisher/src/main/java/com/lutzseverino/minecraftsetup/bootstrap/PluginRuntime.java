package com.lutzseverino.minecraftsetup.bootstrap;

import com.lutzseverino.minecraftsetup.application.AttestationService;
import com.lutzseverino.minecraftsetup.application.ChallengeIssuer;
import com.lutzseverino.minecraftsetup.application.LoginGateDecision;
import com.lutzseverino.minecraftsetup.application.LoginGateService;
import com.lutzseverino.minecraftsetup.application.ManifestPublicationService;
import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings;
import com.lutzseverino.minecraftsetup.domain.GateMode;
import com.lutzseverino.minecraftsetup.domain.GateOutcome;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.SetupCompliancePolicy;
import com.lutzseverino.minecraftsetup.infrastructure.http.LoopbackSetupHttpServer;
import com.lutzseverino.minecraftsetup.infrastructure.manifest.CachedManifestSnapshotProvider;
import com.lutzseverino.minecraftsetup.infrastructure.manifest.ProfileIndexReader;
import com.lutzseverino.minecraftsetup.infrastructure.manifest.ProtocolManifestReader;
import com.lutzseverino.minecraftsetup.infrastructure.messages.MessageCatalogReader;
import com.lutzseverino.minecraftsetup.infrastructure.persistence.InMemoryChallengeRepository;
import com.lutzseverino.minecraftsetup.infrastructure.persistence.JsonComplianceRepository;
import com.lutzseverino.minecraftsetup.infrastructure.persistence.SecureChallengeCodeGenerator;
import com.lutzseverino.minecraftsetup.infrastructure.publisher.AtomicFileManifestPublisher;
import com.lutzseverino.minecraftsetup.platform.bukkit.AdmissionAdapter;
import com.lutzseverino.minecraftsetup.platform.bukkit.AuthMeAdapter;
import com.lutzseverino.minecraftsetup.platform.bukkit.AuthMeLoginListener;
import com.lutzseverino.minecraftsetup.platform.bukkit.BukkitSettingsReader;
import com.lutzseverino.minecraftsetup.platform.bukkit.LoginMessageRenderer;
import com.lutzseverino.minecraftsetup.platform.bukkit.SetupLoginListener;
import com.lutzseverino.minecraftsetup.platform.bukkit.StartupRefusal;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

final class PluginRuntime implements AutoCloseable {
  private final SetupPublisherSettings settings;
  private final CachedManifestSnapshotProvider manifests;
  private final ManifestPublicationService publication;
  private final Listener listener;
  private LoopbackSetupHttpServer httpServer;

  private PluginRuntime(
      SetupPublisherSettings settings,
      CachedManifestSnapshotProvider manifests,
      ManifestPublicationService publication,
      Listener listener,
      LoopbackSetupHttpServer httpServer) {
    this.settings = settings;
    this.manifests = manifests;
    this.publication = publication;
    this.listener = listener;
    this.httpServer = httpServer;
  }

  static PluginRuntime start(Plugin plugin, SetupPublisherSettings settings, PluginRuntime previous)
      throws Exception {
    var manifests = previous == null ? new CachedManifestSnapshotProvider() : previous.manifests;
    var manager = plugin.getServer().getPluginManager();
    settings.gate().validate(plugin.getServer().getOnlineMode(), settings.http());
    var authMe = settings.gate().authMe() ? new AuthMeAdapter(manager) : null;
    var messages = renderer(settings.messages());
    Clock clock = Clock.systemUTC();
    ManifestPublicationService publication =
        new ManifestPublicationService(
            settings.profileSources().isEmpty()
                ? () ->
                    new ManifestGeneration(
                        new ProtocolManifestReader(settings.manifestSource()).read())
                : new ProfileIndexReader(settings.publicUrl(), settings.profileSources()),
            manifests,
            new AtomicFileManifestPublisher(settings.publicationOutput()));
    InMemoryChallengeRepository challenges = new InMemoryChallengeRepository(clock, 10_000);
    ChallengeIssuer challengeIssuer =
        new ChallengeIssuer(
            challenges, new SecureChallengeCodeGenerator(), clock, settings.gate().challengeTtl());
    Path recordsPath = plugin.getDataFolder().toPath().resolve("state/compliance.json");
    SetupCompliancePolicy policy =
        new SetupCompliancePolicy(settings.gate().mode(), settings.gate().failurePolicy());
    var http = settings.http();
    var oldServer = previous == null ? null : previous.httpServer;
    boolean reuse =
        http.enabled() && oldServer != null && oldServer.isBoundTo(http.bindAddress(), http.port());
    LoopbackSetupHttpServer server = reuse ? oldServer : null;
    Listener listener = null;
    ManifestGeneration loaded;
    try {
      if (http.enabled() && !reuse) {
        server = new LoopbackSetupHttpServer(http.bindAddress(), http.port(), manifests);
        server.start();
      }

      // Redemptions use this same lock. Drain saves before reading the file and
      // retire the old writer before a waiting request can save to it.
      synchronized (manifests) {
        var compliance = new JsonComplianceRepository(recordsPath, previous != null);
        var loginGate = new LoginGateService(policy, manifests, compliance, challengeIssuer);
        var attestations =
            new AttestationService(
                challenges, compliance, manifests, clock, new AdmissionAdapter(manager));
        String bypass = settings.gate().bypassPermission();
        if (authMe != null) {
          var login =
              new AuthMeLoginListener(authMe, loginGate, bypass, messages, plugin.getLogger());
          listener = login;
          authMe.register(plugin, login);
          if (settings.gate().mode() == GateMode.ENFORCE) manager.registerEvents(login, plugin);
        } else {
          listener = new SetupLoginListener(loginGate, bypass, messages);
          manager.registerEvents(listener, plugin);
        }

        loaded =
            settings.publishOnStart()
                ? publication.publish()
                : publication.activateWithoutPublishing();
        if (oldServer != null && !reuse) oldServer.deactivate();
        if (server != null) server.activate(attestations, http.trustForwardedFor(), clock);
      }
    } catch (Exception | LinkageError failure) {
      if (listener != null) HandlerList.unregisterAll(listener);
      if (server != null && !reuse) server.close();
      throw failure;
    }

    if (previous != null) {
      if (reuse) previous.httpServer = null;
      previous.close();
    }
    plugin.getLogger().info("Loaded setup manifest " + loaded.approvals().pairs());
    return new PluginRuntime(settings, manifests, publication, listener, server);
  }

  private static LoginMessageRenderer renderer(SetupPublisherSettings.Messages messages)
      throws IOException {
    return messages instanceof SetupPublisherSettings.CatalogSettings catalog
        ? LoginMessageRenderer.catalog(
            MessageCatalogReader.read(catalog.path(), catalog.setupManagerUrl()))
        : LoginMessageRenderer.miniMessage((SetupPublisherSettings.MessageSettings) messages);
  }

  /**
   * After a failed start, keeps players out unless the gate is off or advisory. The configuration
   * is null when it could not be read, so its mode is unknown.
   */
  static boolean refuseEveryone(Plugin plugin, YamlConfiguration config) {
    if (config != null && !BukkitSettingsReader.mayEnforce(config)) return false;
    Component message = Component.text("The setup check is temporarily unavailable.");
    if (config != null) {
      try {
        var messages = BukkitSettingsReader.messages(config, plugin.getDataFolder().toPath());
        var denied = LoginGateDecision.denied(GateOutcome.DENY_FAILURE, Optional.empty());
        message = renderer(messages).render(denied, Locale.ROOT);
      } catch (Exception | LinkageError unusable) {
        // The refusal matters more than its configured text.
      }
    }
    plugin.getServer().getPluginManager().registerEvents(new StartupRefusal(message), plugin);
    plugin.getLogger().severe("Nobody can join until you fix this and restart the server.");
    return true;
  }

  static YamlConfiguration loadConfig(Plugin plugin) throws Exception {
    // Bukkit's own loading logs malformed YAML and silently uses the bundled defaults.
    var config = new YamlConfiguration();
    config.load(plugin.getDataFolder().toPath().resolve("config.yml").toFile());
    var defaults = plugin.getConfig().getDefaults();
    if (defaults != null) config.setDefaults(defaults);
    return config;
  }

  PluginRuntime reload(Plugin plugin) throws Exception {
    var directory = plugin.getDataFolder().toPath();
    return start(plugin, BukkitSettingsReader.read(loadConfig(plugin), directory), this);
  }

  SetupPublisherSettings settings() {
    return settings;
  }

  ManifestGeneration validateManifest() throws Exception {
    return publication.validate();
  }

  ManifestGeneration publishManifest() throws Exception {
    return publication.publish();
  }

  ManifestGeneration currentManifest() throws Exception {
    return manifests.current();
  }

  @Override
  public void close() {
    HandlerList.unregisterAll(listener);
    if (httpServer != null) {
      httpServer.close();
    }
  }
}
