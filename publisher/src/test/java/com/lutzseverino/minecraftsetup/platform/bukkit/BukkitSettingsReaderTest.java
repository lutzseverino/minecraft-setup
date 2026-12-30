package com.lutzseverino.minecraftsetup.platform.bukkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings;
import com.lutzseverino.minecraftsetup.domain.GateMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.MemoryConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      value = {
        "gate: {mode: enforce}                | true",
        "gate: {mode: Enforce, authme: maybe} | true",
        "gate: {mode: enforced}               | true",
        "gate: {mode: 'off'}                  | false",
        "gate: {mode: off}                    | false",
        "gate: {mode: advisory}               | false",
        "http: {enabled: true}                | false",
        "gate: {mode: 'enforce', x: [}        | true",
        "gate: {mode: enforced, x: [}         | true",
        "gate: {mode: 'off', x: [}            | false",
        "gate: {mode: enforce, x: !Closed y}  | true",
        "gate: {mode: 'off', x: !Closed y}    | false",
        "gate: {mode: advisory, x: [}         | false",
        "gate: {mode: no}, x: [               | false",
        "gate: {mode: ' enforce '}, x: [      | true",
        "gate: {mode: 'off'}, x: [ # or enforce | false",
        "gate: {mode: 'off' enforce}          | true",
        "{gate: {mode: 'off'}, x: 'Server #2', gate.mode: enforce | true",
        "{x: '<#ff0000>', gate: {mode: enforce}, y: [ | true",
        "http: [                              | true",
        "{gate: {mode: off}, gate.mode: enforce, x: [} | true",
      })
  void onlyAKnownOffOrAdvisoryModeKeepsAFailedServerOpen(
      String yaml, boolean refuse, @TempDir Path root) throws Exception {
    Files.writeString(root.resolve("config.yml"), yaml);
    assertEquals(refuse, BukkitSettingsReader.mayEnforce(root));
  }

  @Test
  void unreadableConfigStartsWithDefaultsOnlyWhenItCannotEnforce(@TempDir Path root)
      throws Exception {
    config.set("messages.setup-required", "Setup {code}");
    config.set("messages.setup-outdated", "Update {code}");
    config.set("messages.service-unavailable", "Unavailable");
    var file = root.resolve("config.yml");
    assertFalse(BukkitSettingsReader.mayEnforce(root));
    assertEquals(GateMode.OFF, BukkitSettingsReader.readAtStart(config, root).gate().mode());
    Files.writeString(file, "gate:\n  mode: 'off'\nhttp: [");
    assertEquals(GateMode.OFF, BukkitSettingsReader.readAtStart(config, root).gate().mode());
    Files.writeString(file, "gate:\n  mode: enforce\nhttp: [");
    assertThrows(
        InvalidConfigurationException.class, () -> BukkitSettingsReader.readAtStart(config, root));
    Files.delete(file);
    Files.createDirectory(file);
    assertTrue(BukkitSettingsReader.mayEnforce(root));
    assertThrows(IOException.class, () -> BukkitSettingsReader.readAtStart(config, root));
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
