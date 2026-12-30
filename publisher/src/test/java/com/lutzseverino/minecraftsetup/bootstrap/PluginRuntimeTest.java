package com.lutzseverino.minecraftsetup.bootstrap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.lutzseverino.minecraftsetup.application.ManifestUnavailableException;
import com.lutzseverino.minecraftsetup.infrastructure.manifest.CachedManifestSnapshotProvider;
import com.lutzseverino.minecraftsetup.platform.bukkit.BukkitSettingsReader;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginRuntimeTest {
  @Test
  void missingSourceOnReloadKeepsRunningPublication(@TempDir Path root) throws Exception {
    Path source = root.resolve("manifest.json");
    Files.copy(Path.of("../protocol/fixtures/approved-profiles/shared-2026.11.1.json"), source);
    var config = new MemoryConfiguration();
    config.set("manifest.source", "manifest.json");
    config.set("manifest.publish-on-start", true);
    config.set("publication.output", "public/manifest.json");
    config.set("http.bind-address", "127.0.0.1");
    config.set("gate.mode", "off");
    config.set("gate.failure-policy", "allow");
    config.set("gate.challenge-ttl", "10m");
    config.set("gate.bypass-permission", "minecraftsetup.bypass");
    config.set("messages.setup-required", "Setup {code}");
    config.set("messages.setup-outdated", "Update {code}");
    config.set("messages.service-unavailable", "Unavailable");
    var settings = BukkitSettingsReader.read(config, root);
    var manifests = new CachedManifestSnapshotProvider();
    PluginManager manager = stub(PluginManager.class, method -> null);
    Server server =
        stub(
            Server.class,
            method ->
                switch (method) {
                  case "getOnlineMode" -> true;
                  case "getPluginManager" -> manager;
                  default -> throw new AssertionError(method);
                });
    Plugin plugin =
        stub(
            Plugin.class,
            method ->
                switch (method) {
                  case "getServer" -> server;
                  case "getDataFolder" -> root.toFile();
                  case "getLogger" -> Logger.getAnonymousLogger();
                  default -> throw new AssertionError(method);
                });

    try (var active = PluginRuntime.start(plugin, settings, manifests, () -> {})) {
      var original = active.currentManifest();
      byte[] published = Files.readAllBytes(settings.publicationOutput());
      Files.delete(source);
      var error =
          assertThrows(
              ManifestUnavailableException.class,
              () ->
                  PluginRuntime.start(
                      plugin, settings, manifests, () -> fail("stopped the running plugin")));
      assertTrue(error.getMessage().contains(source.toString()));
      assertFalse(Files.exists(source));
      assertSame(original, active.currentManifest());
      assertArrayEquals(published, Files.readAllBytes(settings.publicationOutput()));
    }
  }

  private static <T> T stub(Class<T> type, Function<String, Object> calls) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) -> calls.apply(method.getName())));
  }
}
