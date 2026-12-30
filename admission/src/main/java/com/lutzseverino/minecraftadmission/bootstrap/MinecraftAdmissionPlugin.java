package com.lutzseverino.minecraftadmission.bootstrap;

import com.lutzseverino.minecraftadmission.application.*;
import com.lutzseverino.minecraftadmission.infrastructure.*;
import com.lutzseverino.minecraftadmission.platform.bukkit.*;
import java.io.IOException;
import java.nio.file.*;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class MinecraftAdmissionPlugin extends JavaPlugin {
  @Override
  public void onEnable() {
    String stage = "enable the whitelist";
    try {
      getServer().setWhitelist(true);
      if (getServer().getOnlineMode())
        throw new IllegalArgumentException(
            "MinecraftAdmission requires offline mode (online-mode=false)");
      stage = "load config.yml and messages.catalog";
      saveDefaultConfig();
      var directory = getDataFolder().toPath().toRealPath();
      var messages = loadMessages(directory);
      var whitelist = new Whitelist(getServer(), messages);
      stage = "load admission.json";
      var file = new RecordFile(directory.resolve("admission.json"));
      var admission = new Admission(file.load(), file, whitelist, System::currentTimeMillis);
      stage = "synchronize the whitelist";
      admission.reconcile(whitelist.entries());
      stage = "register admission and AuthMe listeners";
      var manager = getServer().getPluginManager();
      var auth = new AuthMeAdapter(manager);
      var listener = new AdmissionListener(admission, auth, messages);
      auth.register(this, listener);
      manager.registerEvents(listener, this);
      getCommand("invite").setExecutor(new InviteCommand(new Commands(admission), auth, messages));
    } catch (Exception | LinkageError failure) {
      getLogger().severe("Could not " + stage + ": " + failure.getMessage());
      getServer().getPluginManager().disablePlugin(this);
    }
  }

  private Messages loadMessages(Path directory) throws IOException, InvalidConfigurationException {
    var config = new YamlConfiguration();
    config.load(directory.resolve("config.yml").toFile());
    var setting = config.get("messages.catalog", "messages.json");
    if (!(setting instanceof String name) || name.isBlank() || Path.of(name).isAbsolute())
      throw new IllegalArgumentException("messages.catalog must be a relative file name");
    var path = directory.resolve(name).normalize();
    if (!path.startsWith(directory) || path.equals(directory.resolve("admission.json")))
      throw new IllegalArgumentException("Invalid messages.catalog path");
    if (path.equals(directory.resolve("messages.json"))
        && Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) saveResource("messages.json", false);
    if (!path.toRealPath().startsWith(directory))
      throw new IllegalArgumentException("messages.catalog must be inside the data folder");
    return new Messages(MessageCatalogReader.read(path));
  }
}
