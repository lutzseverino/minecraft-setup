package com.lutzseverino.minecraftsetup.platform.bukkit;

import com.lutzseverino.minecraftsetup.application.LoginGateDecision;
import com.lutzseverino.minecraftsetup.application.LoginGateService;
import com.lutzseverino.minecraftsetup.domain.GateOutcome;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;

public final class SetupLoginListener implements Listener {
  private final LoginGateService gate;
  private final String bypassPermission;
  private final LoginMessageRenderer messages;

  public SetupLoginListener(
      LoginGateService gate, String bypassPermission, LoginMessageRenderer messages) {
    this.gate = gate;
    this.bypassPermission = bypassPermission;
    this.messages = messages;
  }

  @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
  public void onLogin(PlayerLoginEvent event) {
    if (event.getResult() != PlayerLoginEvent.Result.ALLOWED) {
      return;
    }
    boolean bypass = event.getPlayer().hasPermission(bypassPermission);
    LoginGateDecision decision = gate.decide(event.getPlayer().getUniqueId(), bypass);
    if (!decision.outcome().denied()) {
      return;
    }

    event.disallow(
        PlayerLoginEvent.Result.KICK_OTHER, messages.render(decision, event.getPlayer().locale()));
  }

  @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
  public void onJoin(PlayerJoinEvent event) {
    boolean bypass = event.getPlayer().hasPermission(bypassPermission);
    LoginGateDecision decision = gate.decide(event.getPlayer().getUniqueId(), bypass);
    if (decision.outcome() != GateOutcome.ALLOW_ADVISORY_REQUIRED
        && decision.outcome() != GateOutcome.ALLOW_ADVISORY_OUTDATED) {
      return;
    }
    event.getPlayer().sendMessage(messages.render(decision, event.getPlayer().locale()));
  }
}
