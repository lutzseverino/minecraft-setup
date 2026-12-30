package com.lutzseverino.minecraftsetup.platform.bukkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.bukkit.configuration.MemoryConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BukkitSettingsReaderTest {
  private final MemoryConfiguration config = new MemoryConfiguration();

  BukkitSettingsReaderTest() {
    config.set("manifest.source", "original.json");
    config.set("publication.output", "public/manifest.json");
    config.set("http.bind-address", "127.0.0.1");
    config.set("gate.mode", "off");
    config.set("gate.failure-policy", "allow");
    config.set("gate.challenge-ttl", "10m");
    config.set("gate.bypass-permission", "minecraftsetup.bypass");
  }

  @Test
  void oldConfigsDefaultToSingleManifestAndPaperLogin(@TempDir Path root) {
    config.set("messages.setup-required", "Setup {code}");
    config.set("messages.setup-outdated", "Update {code}");
    config.set("messages.service-unavailable", "Unavailable");
    var settings = BukkitSettingsReader.read(config, root);
    assertTrue(settings.profileSources().isEmpty());
    assertEquals(root.resolve("original.json"), settings.manifestSource());
    assertFalse(settings.gate().authMe());
    assertInstanceOf(SetupPublisherSettings.MessageSettings.class, settings.messages());
  }

  @Test
  void onlyOffAndAdvisoryNeverEnforce() {
    for (Object mode : List.of("off", false, "advisory")) {
      config.set("gate.mode", mode);
      assertFalse(BukkitSettingsReader.mayEnforce(config));
    }
    for (Object mode : List.of("enforce", "Enforce", "enforced", "")) {
      config.set("gate.mode", mode);
      assertTrue(BukkitSettingsReader.mayEnforce(config));
    }
  }

  @Test
  void indexedSourcesIgnoreLegacyPathAndKeepOrder(@TempDir Path root) throws Exception {
    config.set("profiles.sources", List.of("visual.json", "baseline.json"));
    config.set("profiles.public-url", "https://example.org");
    config.set("manifest.source", "../ignored");
    config.set("gate.authme", true);
    config.set("messages.catalog", "catalog.json");
    config.set("messages.setup-manager-url", "https://example.org/download");
    var settings = BukkitSettingsReader.read(config, root);
    assertTrue(settings.gate().authMe());
    assertEquals(
        List.of(root.resolve("visual.json"), root.resolve("baseline.json")),
        settings.profileSources());
    assertEquals("https://example.org", settings.publicUrl());
    assertInstanceOf(SetupPublisherSettings.CatalogSettings.class, settings.messages());
    config.set("messages.catalog", "../escape");
    assertThrows(IllegalArgumentException.class, () -> BukkitSettingsReader.read(config, root));
    config.set("messages.catalog", "catalog.json");
    config.set("profiles.sources", List.of("../escape"));
    assertThrows(IllegalArgumentException.class, () -> BukkitSettingsReader.read(config, root));
    Files.createSymbolicLink(root.resolve("outside"), root.getParent());
    config.set("profiles.sources", List.of("outside/file.json"));
    assertThrows(IllegalArgumentException.class, () -> BukkitSettingsReader.read(config, root));
  }
}
