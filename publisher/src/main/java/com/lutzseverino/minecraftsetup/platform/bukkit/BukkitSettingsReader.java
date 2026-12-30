package com.lutzseverino.minecraftsetup.platform.bukkit;

import com.lutzseverino.minecraftsetup.config.DurationParser;
import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings;
import com.lutzseverino.minecraftsetup.domain.FailurePolicy;
import com.lutzseverino.minecraftsetup.domain.GateMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.configuration.ConfigurationSection;

public final class BukkitSettingsReader {
  private BukkitSettingsReader() {}

  public static SetupPublisherSettings read(ConfigurationSection config, Path dataDirectory) {
    dataDirectory = dataDirectory.toAbsolutePath().normalize();
    var raw = config.get("profiles.sources", List.of());
    if (!(raw instanceof List<?> paths))
      throw new IllegalArgumentException("profiles.sources must be a list of paths");
    var sources = new ArrayList<Path>();
    for (Object path : paths) {
      if (!(path instanceof String name) || name.isBlank())
        throw new IllegalArgumentException("Invalid path in profiles.sources");
      sources.add(ownedPath(dataDirectory, name));
    }
    Path source =
        sources.isEmpty()
            ? ownedPath(dataDirectory, required(config, "manifest.source"))
            : sources.get(0);
    Path output = ownedPath(dataDirectory, required(config, "publication.output"));

    SetupPublisherSettings.HttpSettings http =
        new SetupPublisherSettings.HttpSettings(
            config.getBoolean("http.enabled", false),
            required(config, "http.bind-address"),
            config.getInt("http.port", 8765),
            config.getBoolean("http.trust-forwarded-for", false));
    SetupPublisherSettings.GateSettings gate =
        new SetupPublisherSettings.GateSettings(
            gateMode(required(config, "gate.mode")),
            config.getBoolean("gate.identity-forwarding-trusted", false),
            config.getBoolean("gate.authme", false),
            enumValue(FailurePolicy.class, required(config, "gate.failure-policy")),
            DurationParser.parse(required(config, "gate.challenge-ttl")),
            required(config, "gate.bypass-permission"));
    return new SetupPublisherSettings(
        source,
        sources,
        config.getString("profiles.public-url", ""),
        config.getBoolean("manifest.publish-on-start", false),
        output,
        http,
        gate,
        messages(config, dataDirectory));
  }

  public static SetupPublisherSettings.Messages messages(
      ConfigurationSection config, Path dataDirectory) {
    String catalog = config.getString("messages.catalog", "");
    return !catalog.isBlank()
        ? new SetupPublisherSettings.CatalogSettings(
            ownedPath(dataDirectory.toAbsolutePath().normalize(), catalog),
            required(config, "messages.setup-manager-url"))
        : new SetupPublisherSettings.MessageSettings(
            required(config, "messages.setup-required"),
            required(config, "messages.setup-outdated"),
            required(config, "messages.service-unavailable"));
  }

  /** False only when the mode is off or advisory. An invalid mode may have meant enforce. */
  public static boolean mayEnforce(ConfigurationSection config) {
    try {
      return gateMode(required(config, "gate.mode")) == GateMode.ENFORCE;
    } catch (IllegalArgumentException invalid) {
      return true;
    }
  }

  private static Path ownedPath(Path root, String configuredPath) {
    Path configured = Path.of(configuredPath);
    if (configured.isAbsolute()) {
      throw new IllegalArgumentException("Configured files must stay in the plugin data folder");
    }
    Path resolved = root.resolve(configured).normalize();
    if (!resolved.startsWith(root)) {
      throw new IllegalArgumentException("Configured files must stay in the plugin data folder");
    }
    for (Path path = resolved; !path.equals(root); path = path.getParent()) {
      if (Files.isSymbolicLink(path)) {
        try {
          if (!path.toRealPath().startsWith(root.toRealPath())) {
            throw new IllegalArgumentException(
                "Configured files must stay in the plugin data folder");
          }
        } catch (IOException ex) {
          throw new IllegalArgumentException("Cannot resolve configured path " + path, ex);
        }
      }
    }
    return resolved;
  }

  private static String required(ConfigurationSection config, String path) {
    String value = config.getString(path);
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("Missing config value: " + path);
    }
    return value;
  }

  private static <T extends Enum<T>> T enumValue(Class<T> type, String value) {
    try {
      return Enum.valueOf(type, value.strip().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException(
          "Unsupported " + type.getSimpleName() + ": " + value, exception);
    }
  }

  private static GateMode gateMode(String value) {
    if (value.equalsIgnoreCase("false")) {
      return GateMode.OFF;
    }
    return enumValue(GateMode.class, value);
  }
}
