package com.lutzseverino.minecraftsetup.bootstrap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.lutzseverino.minecraftsetup.application.ManifestUnavailableException;
import com.lutzseverino.minecraftsetup.application.PublicationException;
import com.lutzseverino.minecraftsetup.application.RepositoryException;
import com.lutzseverino.minecraftsetup.infrastructure.http.LoopbackSetupHttpServer;
import com.lutzseverino.minecraftsetup.platform.bukkit.BukkitSettingsReader;
import com.lutzseverino.minecraftsetup.platform.bukkit.SetupLoginListener;
import com.lutzseverino.minecraftsetup.platform.bukkit.StartupRefusal;
import java.lang.reflect.Proxy;
import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Server;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PluginRuntimeTest {
  private static final Path FIXTURES = Path.of("../protocol/fixtures/approved-profiles");
  private static final HttpClient CLIENT = HttpClient.newHttpClient();
  @TempDir Path root;
  private final YamlConfiguration config = new YamlConfiguration();
  private boolean failRegistration;
  private StartupRefusal refusal;
  private boolean unreadable;
  private Plugin plugin;
  private PluginRuntime active;
  private Path source;
  private int port;

  @BeforeEach
  void start() throws Exception {
    source = root.resolve("manifest.json");
    Files.copy(FIXTURES.resolve("shared-2026.11.1.json"), source);
    port = freePort();
    var defaults = new YamlConfiguration();
    defaults.load(Path.of("src/main/resources/config.yml").toFile());
    config.setDefaults(defaults);
    config.set("manifest.publish-on-start", true);
    config.set("http.enabled", true);
    config.set("http.port", port);
    config.set("http.trust-forwarded-for", true);
    config.set("gate.mode", "enforce");
    config.set("messages.setup-required", "Setup {code}");
    PluginManager manager =
        (PluginManager)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {PluginManager.class},
                (proxy, method, args) -> {
                  assertEquals("registerEvents", method.getName());
                  if (args[0] instanceof StartupRefusal startup) {
                    refusal = startup;
                    return null;
                  }
                  var listener = (SetupLoginListener) args[0];
                  PlayerLoginEvent.getHandlerList()
                      .register(
                          new RegisteredListener(
                              listener,
                              (ignored, event) -> listener.onLogin((PlayerLoginEvent) event),
                              EventPriority.HIGHEST,
                              plugin,
                              true));
                  if (failRegistration) throw new IllegalStateException("Registration failed");
                  return null;
                });
    Server server =
        stub(
            Server.class,
            method ->
                switch (method) {
                  case "getOnlineMode" -> true;
                  case "getPluginManager" -> manager;
                  default -> throw new AssertionError(method);
                });
    plugin =
        stub(
            Plugin.class,
            method ->
                switch (method) {
                  case "getServer" -> server;
                  case "getConfig" -> {
                    if (unreadable) throw new IllegalStateException("Unreadable");
                    yield config;
                  }
                  case "getDataFolder" -> root.toFile();
                  case "getLogger" -> Logger.getAnonymousLogger();
                  default -> throw new AssertionError(method);
                });
    active = PluginRuntime.start(plugin, BukkitSettingsReader.read(config, root), null);
    Files.copy(
        FIXTURES.resolve("shared-2026.11.2.json"), source, StandardCopyOption.REPLACE_EXISTING);
  }

  @AfterEach
  void stop() {
    if (active != null) active.close();
    HandlerList.unregisterAll();
  }

  private void reload() throws Exception {
    config.save(root.resolve("config.yml").toFile());
    active = active.reload(plugin);
  }

  @Test
  void failedSaveRefusesPlayersWhileEnforcingEvenWhenTheFailurePolicyAllows() throws Exception {
    assertEquals("allow", config.getString("gate.failure-policy"));
    UUID player = UUID.randomUUID();
    String code = challenge(player);
    Files.writeString(root.resolve("state"), "not a directory");
    assertEquals(503, redeem(port, code));
    var event = login(player);
    assertEquals(PlayerLoginEvent.Result.KICK_OTHER, event.getResult());
    assertTrue(plain(event.kickMessage()).contains("temporarily unavailable"));
  }

  @Test
  void messagesMiniMessageCannotParseStillRefuse() throws Exception {
    config.set("messages.setup-required", "\u00a7cSetup {code}");
    config.set("messages.service-unavailable", "\u00a7cClosed");
    reload();
    UUID player = UUID.randomUUID();
    String code = challenge(player);
    Files.writeString(root.resolve("state"), "not a directory");
    assertEquals(503, redeem(port, code));
    var event = login(player);
    assertEquals(PlayerLoginEvent.Result.KICK_OTHER, event.getResult());
    assertEquals("\u00a7cClosed", plain(event.kickMessage()));
  }

  @Test
  void failedStartRefusesEveryoneOnlyWhileEnforcing() throws Exception {
    for (String mode : List.of("off", "advisory")) {
      config.set("gate.mode", mode);
      config.save(root.resolve("config.yml").toFile());
      assertFalse(PluginRuntime.refuseEveryone(plugin));
      assertNull(refusal);
    }
    config.set("gate.mode", "enforce");
    config.set("messages.service-unavailable", "<red>Closed</red>");
    config.save(root.resolve("config.yml").toFile());
    assertEquals("Closed", refusedAtStart());
    config.set("messages.catalog", "missing.json");
    assertEquals("The setup check is temporarily unavailable.", refusedAtStart());
    // YAML tags such as !Closed throw an unchecked exception that Bukkit does not handle.
    Files.writeString(root.resolve("config.yml"), "gate:\n  mode: enforce\nmessages: !Closed");
    unreadable = true;
    assertEquals("The setup check is temporarily unavailable.", refusedAtStart());
  }

  private String refusedAtStart() throws Exception {
    assertTrue(PluginRuntime.refuseEveryone(plugin));
    var profile = stub(PlayerProfile.class, method -> null);
    var event =
        new AsyncPlayerPreLoginEvent(
            "Alex",
            InetAddress.getLoopbackAddress(),
            InetAddress.getLoopbackAddress(),
            UUID.randomUUID(),
            profile,
            "localhost");
    refusal.refuse(event);
    assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, event.getLoginResult());
    return plain(event.kickMessage());
  }

  private static String plain(Component text) {
    return PlainTextComponentSerializer.plainText().serialize(text);
  }

  @Test
  void missingSourceOnReloadKeepsRunningPublication() throws Exception {
    Files.delete(source);
    var error = failedReload(ManifestUnavailableException.class);
    assertTrue(error.getMessage().contains(source.toString()));
    assertTrue(Files.notExists(source));
  }

  @Test
  void excessiveChallengeLifetimeKeepsRunningSetup() throws Exception {
    config.set("gate.challenge-ttl", "16m");
    failedReload(IllegalArgumentException.class);
  }

  @Test
  void occupiedPortKeepsRunningSetup() throws Exception {
    try (var occupied = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      config.set("http.port", occupied.getLocalPort());
      failedReload(BindException.class);
    }
  }

  @Test
  void unreadableComplianceKeepsRunningSetup() throws Exception {
    Files.createDirectories(root.resolve("state"));
    Files.writeString(root.resolve("state/compliance.json"), "invalid json");
    failedReload(RepositoryException.class);
  }

  @Test
  void unknownComplianceFileExistenceKeepsRunningSetup() throws Exception {
    Path file = Files.createDirectories(root.resolve("state")).resolve("compliance.json");
    Files.createSymbolicLink(file, file.getFileName());
    assertFalse(Files.exists(file));
    assertFalse(Files.notExists(file));
    failedReload(RepositoryException.class);
  }

  @Test
  void partialListenerRegistrationIsUndone() throws Exception {
    failRegistration = true;
    failedReload(IllegalStateException.class);
  }

  @Test
  void failedPublicationReleasesNewPortAndKeepsRunningSetup() throws Exception {
    int nextPort = freePort();
    config.set("http.port", nextPort);
    Files.copy(FIXTURES.resolve("baseline-2026.11.3.json"), root.resolve("next.json"));
    config.set("profiles.sources", List.of("next.json"));
    config.set("profiles.public-url", "https://example.org");
    // Fail the final index rename after writing the new immutable document.
    Files.createDirectory(root.resolve("public/profiles.json"));
    failedReload(PublicationException.class);
    assertTrue(Files.notExists(root.resolve("public/manifests")));
    try (var rebound = new ServerSocket(nextPort, 1, InetAddress.getByName("127.0.0.1"))) {
      assertEquals(nextPort, rebound.getLocalPort());
    }
  }

  @Test
  void invalidYamlDoesNotFallBackToGateOff() throws Exception {
    failedReload(InvalidConfigurationException.class, "gate: [");
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void successfulReloadReplacesApprovalsAndCodes(boolean changePort) throws Exception {
    int nextPort = changePort ? freePort() : port;
    config.set("http.port", nextPort);
    String code = challenge(UUID.randomUUID());
    var original = active.currentManifest();
    reload();
    assertEquals(nextPort, active.settings().http().port());
    assertNotEquals(original.approvals(), active.currentManifest().approvals());
    assertArrayEquals(
        Files.readAllBytes(source), Files.readAllBytes(active.settings().publicationOutput()));
    assertArrayEquals(Files.readAllBytes(source), manifest(nextPort));
    if (changePort) {
      try (var rebound = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) {
        assertEquals(port, rebound.getLocalPort());
      }
    }
    assertEquals(404, redeem(nextPort, code));
    UUID player = UUID.randomUUID();
    assertEquals(200, redeem(nextPort, challenge(player)));
    reload();
    assertEquals(PlayerLoginEvent.Result.ALLOWED, login(player).getResult());
  }

  private <T extends Exception> T failedReload(Class<T> expected) throws Exception {
    return failedReload(expected, config.saveToString());
  }

  private <T extends Exception> T failedReload(Class<T> expected, String yaml) throws Exception {
    Files.writeString(root.resolve("config.yml"), yaml);
    var settings = active.settings();
    var original = active.currentManifest();
    byte[] published = Files.readAllBytes(settings.publicationOutput());
    var listener = listener();
    UUID player = UUID.randomUUID();
    String code = challenge(player);
    T error = assertThrows(expected, () -> active = active.reload(plugin));
    assertSame(settings, active.settings());
    assertSame(original, active.currentManifest());
    assertArrayEquals(published, Files.readAllBytes(settings.publicationOutput()));
    assertArrayEquals(published, manifest(port));
    assertSame(listener, listener());
    assertEquals(code, challenge(player));
    assertEquals(200, redeem(port, code));
    assertEquals(PlayerLoginEvent.Result.ALLOWED, login(player).getResult());
    return error;
  }

  private static RegisteredListener listener() {
    var listeners = PlayerLoginEvent.getHandlerList().getRegisteredListeners();
    assertEquals(1, listeners.length);
    return listeners[0];
  }

  private static PlayerLoginEvent login(UUID id) throws Exception {
    Player player =
        stub(
            Player.class,
            method ->
                switch (method) {
                  case "getUniqueId" -> id;
                  case "locale" -> Locale.ENGLISH;
                  case "hasPermission" -> false;
                  default -> throw new AssertionError(method);
                });
    var event = new PlayerLoginEvent(player, "localhost", InetAddress.getLoopbackAddress());
    listener().callEvent(event);
    return event;
  }

  private static String challenge(UUID id) throws Exception {
    var event = login(id);
    assertEquals(PlayerLoginEvent.Result.KICK_OTHER, event.getResult());
    return PlainTextComponentSerializer.plainText().serialize(event.kickMessage()).split(" ")[1];
  }

  private static int freePort() throws Exception {
    try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      return socket.getLocalPort();
    }
  }

  private static byte[] manifest(int port) throws Exception {
    var url = URI.create("http://127.0.0.1:" + port + LoopbackSetupHttpServer.MANIFEST_PATH);
    var response =
        CLIENT.send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofByteArray());
    assertEquals(200, response.statusCode());
    return response.body();
  }

  private int redeem(int port, String code) throws Exception {
    var url = URI.create("http://127.0.0.1:" + port + LoopbackSetupHttpServer.ATTESTATION_PATH);
    String body =
        """
        {"protocolVersion":1,"challenge":"%s","manifestFingerprint":"%s",
         "profileId":"baseline","client":{"name":"test","version":"1"}}
        """
            .formatted(code, active.currentManifest().defaultManifest().fingerprint().value());
    var request =
        HttpRequest.newBuilder(url)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    return CLIENT.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
  }

  private static <T> T stub(Class<T> type, Function<String, Object> calls) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) -> calls.apply(method.getName())));
  }
}
