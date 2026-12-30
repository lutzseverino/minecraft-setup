package com.lutzseverino.minecraftsetup.platform.bukkit;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.lutzseverino.minecraftsetup.config.DurationParser;
import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings;
import com.lutzseverino.minecraftsetup.domain.FailurePolicy;
import com.lutzseverino.minecraftsetup.domain.GateMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

public final class BukkitSettingsReader {
  private static final String CONFIG = "config.yml";
  private static final Pattern COMMENT = Pattern.compile("(?m)(^|\\s)#.*");
  private static final Pattern MODE =
      Pattern.compile("(?<![\\w-])mode[\"']?[ \\t]*:[ \\t]*[\"']?[ \\t]*([\\w-]*)");
  private static final Pattern OPEN = Pattern.compile("(?i)off|false|no|advisory");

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

  /**
   * Bukkit replaces a config.yml it cannot read with the bundled defaults, which turn the gate off.
   * That must not open a server that enforces the check.
   */
  public static SetupPublisherSettings readAtStart(ConfigurationSection config, Path dataDirectory)
      throws IOException, InvalidConfigurationException {
    try {
      new YamlConfiguration().load(dataDirectory.resolve(CONFIG).toFile());
    } catch (IOException | InvalidConfigurationException unreadable) {
      if (mayEnforce(dataDirectory)) throw unreadable;
    }
    return read(config, dataDirectory);
  }

  /**
   * False only when the mode is known to be off or advisory. Paper's own reading wins. If it cannot
   * read the file, every mode still written there must say so. A missing file means the default,
   * off.
   */
  public static boolean mayEnforce(Path dataDirectory) {
    try {
      var text = new String(Files.readAllBytes(dataDirectory.resolve(CONFIG)), UTF_8);
      var config = new YamlConfiguration();
      try {
        config.loadFromString(text);
      } catch (InvalidConfigurationException | RuntimeException malformed) {
        var modes = MODE.matcher(COMMENT.matcher(text).replaceAll("")).results().toList();
        return modes.isEmpty()
            || !modes.stream().allMatch(mode -> OPEN.matcher(mode.group(1)).matches());
      }
      return gateMode(config.getString("gate.mode", "off")) == GateMode.ENFORCE;
    } catch (NoSuchFileException missing) {
      return false;
    } catch (IOException | RuntimeException unknown) {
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
