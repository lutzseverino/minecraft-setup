package com.lutzseverino.minecraftsetup.platform.bukkit;

import com.lutzseverino.minecraftsetup.application.LoginGateService;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

public record AuthMeLoginListener(
    Confirmation confirmation,
    LoginGateService gate,
    String bypassPermission,
    LoginMessageRenderer messages,
    Logger logger)
    implements Listener {
  @FunctionalInterface
  public interface Confirmation {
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
}
