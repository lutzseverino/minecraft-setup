package com.lutzseverino.minecraftsetup.platform.bukkit;

import com.lutzseverino.minecraftsetup.application.LoginGateDecision;
import com.lutzseverino.minecraftsetup.application.LoginGateService;
import com.lutzseverino.minecraftsetup.domain.GateOutcome;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.PluginDisableEvent;

public record AuthMeLoginListener(
    Confirmation confirmation,
    LoginGateService gate,
    String bypassPermission,
    LoginMessageRenderer messages,
    Logger logger)
    implements Listener {
  public interface Confirmation {
    boolean enabled();

    boolean authenticated(Player player);
  }

  public void login(Player player) {
    if (player == null || !player.isOnline() || !confirmation.authenticated(player)) {
      logger.warning(
          "AuthMe login could not be confirmed for this connection. Skipping setup check.");
      return;
    }
    var decision = gate.decide(player.getUniqueId(), player.hasPermission(bypassPermission));
    if (decision.outcome().denied()) {
      player.kick(messages.render(decision, player.locale()));
    } else if (decision.outcome().needsSetup()) {
      player.sendMessage(messages.render(decision, player.locale()));
    }
  }

  // Without AuthMe nobody signs in, so login() never runs and nobody would be checked.
  // The three handlers below are registered only while enforcing.
  @EventHandler(priority = EventPriority.HIGHEST)
  public void connect(AsyncPlayerPreLoginEvent event) {
    if (!confirmation.enabled())
      event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, unavailable(Locale.ROOT));
  }

  // AuthMe can stop after a connection passed the earlier check.
  @EventHandler(priority = EventPriority.LOWEST)
  public void join(PlayerJoinEvent event) {
    if (!confirmation.enabled()) refuse(event.getPlayer());
  }

  // This fires while AuthMe still knows who signed in.
  @EventHandler
  public void disabled(PluginDisableEvent event) {
    var plugin = event.getPlugin();
    if (plugin.getName().equals("AuthMe")) kickUnauthenticated(plugin.getServer());
  }

  void kickUnauthenticated(Server server) {
    for (var player : List.copyOf(server.getOnlinePlayers()))
      if (!confirmation.authenticated(player)) refuse(player);
  }

  private void refuse(Player player) {
    player.kick(unavailable(player.locale()));
  }

  private Component unavailable(Locale locale) {
    var denied = LoginGateDecision.denied(GateOutcome.DENY_FAILURE, Optional.empty());
    return messages.render(denied, locale);
  }
}
