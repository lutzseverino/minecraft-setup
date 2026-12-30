package com.lutzseverino.minecraftsetup.platform.bukkit;

import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

public record StartupRefusal(Component message) implements Listener {
  @EventHandler(priority = EventPriority.HIGHEST)
  public void refuse(AsyncPlayerPreLoginEvent event) {
    event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, message);
  }
}
