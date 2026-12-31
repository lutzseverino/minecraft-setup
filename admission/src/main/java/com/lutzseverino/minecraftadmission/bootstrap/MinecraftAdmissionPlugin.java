package com.lutzseverino.minecraftadmission.bootstrap;

import com.destroystokyo.paper.event.profile.ProfileWhitelistVerifyEvent;
import com.lutzseverino.minecraftadmission.application.*;
import com.lutzseverino.minecraftadmission.infrastructure.*;
import com.lutzseverino.minecraftadmission.platform.bukkit.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.Map;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.*;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

public final class MinecraftAdmissionPlugin extends JavaPlugin {
  private volatile Admission running;

  /**
   * Finds whom an invitation code is for. Other plugins call this by reflection, from any thread.
   * It changes nothing, so the player still has to enter the code in the game.
   *
   * @return the invited player's UUID, {@code "expired"}, or {@code "unknown"} for any other code
   * @throws IllegalStateException if invitations cannot be checked because admission did not start
   */
  public String invitedPlayer(String code) {
    var admission = running;
    if (admission == null) throw new IllegalStateException("Admission is not running");
    return admission.invited(code);
  }

  @Override
  public void onEnable() {
    Messages messages = null;
    String stage = "enable the whitelist";
    try {
      getServer().setWhitelist(true);
      stage = "verify offline mode";
      if (getServer().getOnlineMode())
        throw new IllegalArgumentException(
            "MinecraftAdmission requires offline mode (online-mode=false)");
      stage = "load config.yml and messages.catalog";
      saveDefaultConfig();
      var directory = getDataFolder().toPath().toRealPath();
      messages = loadMessages(directory);
      var whitelist = new Whitelist(getServer(), messages);
      stage = "load admission.json";
      var file = new RecordFile(directory.resolve("admission.json"));
      var admission = new Admission(file.load(), file, whitelist, System::currentTimeMillis);
      stage = "empty the whitelist";
      admission.clearWhitelist(whitelist.entries());
      stage = "register admission and AuthMe listeners";
      var manager = getServer().getPluginManager();
      var auth = new AuthMeAdapter(this);
      var listener = new AdmissionListener(admission, auth, messages);
      auth.register(listener);
      manager.registerEvents(listener, this);
      getCommand("invite").setExecutor(new InviteCommand(new Commands(admission), auth, messages));
      running = admission;
    } catch (Exception | LinkageError failure) {
      HandlerList.unregisterAll(this);
      getLogger()
          .severe(
              "Could not "
                  + stage
                  + ": "
                  + failure.toString().lines().findFirst().orElseThrow()
                  + ". Nobody can join until you fix this and restart the server.");
      refuseEveryone(this, messages);
    }
  }

  public static void refuseEveryone(Plugin plugin, Messages messages) {
    var server = plugin.getServer();
    server.getPluginManager().registerEvents(new Refusal(messages), plugin);
    // If Paper cannot load this plugin next time, only an empty whitelist keeps players out.
    try {
      new Whitelist(server, messages).empty(plugin.getLogger());
    } catch (RuntimeException unsaved) {
      plugin.getLogger().severe("Could not empty the whitelist: " + unsaved.getMessage());
    }
  }

  public record Refusal(Messages messages) implements Listener {
    public Refusal {
      if (messages == null) messages = new Messages(MessageCatalogReader.bundled());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void verify(ProfileWhitelistVerifyEvent event) {
      event.setWhitelisted(false);
      event.kickMessage(messages.render("invite.unavailable", null, Map.of()));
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
