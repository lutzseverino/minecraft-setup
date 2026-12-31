package com.lutzseverino.minecraftadmission.platform.bukkit;

import com.destroystokyo.paper.ClientOption;
import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import com.destroystokyo.paper.event.profile.ProfileWhitelistVerifyEvent;
import com.lutzseverino.minecraftadmission.application.Admission;
import com.lutzseverino.minecraftadmission.application.Sessions;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.util.*;
import java.util.function.Supplier;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;

public final class AdmissionListener implements Listener {
  public interface Accounts {
    boolean enabled();

    boolean authenticated(Player player);

    void unregister(Player player);
  }

  private static final Key SUBMIT = Key.key("minecraftadmission", "submit");
  private final Admission admission;
  private final Sessions sessions;
  private final Accounts auth;
  private final Messages messages;

  public AdmissionListener(Admission admission, Accounts auth, Messages messages) {
    this.admission = admission;
    this.sessions = new Sessions(admission);
    this.auth = auth;
    this.messages = messages;
  }

  @EventHandler(priority = EventPriority.HIGHEST)
  public void verify(ProfileWhitelistVerifyEvent event) {
    String reason;
    try {
      reason =
          auth.enabled()
              ? admission.refusal(Objects.requireNonNull(event.getPlayerProfile().getId()))
              : "invite.unavailable";
    } catch (RuntimeException e) {
      reason = "invite.unavailable";
    }
    event.setWhitelisted(reason == null);
    if (reason != null)
      event.kickMessage(refusal(reason, null, () -> event.getPlayerProfile().getName()));
  }

  @EventHandler(priority = EventPriority.LOW)
  public void configure(AsyncPlayerConnectionConfigureEvent event) {
    var connection = event.getConnection();
    String tag = connection.getClientOption(ClientOption.LOCALE);
    Locale locale = tag == null ? null : Locale.forLanguageTag(tag.replace('_', '-'));
    String reason;
    try {
      reason =
          !auth.enabled()
              ? "invite.unavailable"
              : sessions.configure(
                  connection.getProfile().getId(),
                  connection.getAddress(),
                  connection,
                  connection::isConnected,
                  () -> connection.getAudience().showDialog(dialog(locale)));
    } catch (RuntimeException e) {
      reason = "invite.unavailable";
    }
    if (reason != null && connection.isConnected())
      connection.disconnect(refusal(reason, locale, () -> connection.getProfile().getName()));
  }

  private Dialog dialog(Locale locale) {
    var title = messages.render("invite.code-title", locale, Map.of());
    var prompt = messages.render("invite.code-prompt", locale, Map.of());
    var label = messages.render("invite.code-label", locale, Map.of());
    var submit = messages.render("invite.code-submit", locale, Map.of());
    var base =
        DialogBase.builder(title)
            .canCloseWithEscape(false)
            .body(List.of(DialogBody.plainMessage(prompt)))
            .inputs(List.of(DialogInput.text("code", label).build()))
            .build();
    var button =
        ActionButton.builder(submit).action(DialogAction.customClick(SUBMIT, null)).build();
    return Dialog.create(factory -> factory.empty().base(base).type(DialogType.notice(button)));
  }

  // AuthMe can stop after a connection passed the earlier checks.
  @EventHandler(priority = EventPriority.LOWEST)
  public void join(PlayerJoinEvent event) {
    if (!auth.enabled()) kick(event.getPlayer(), "invite.unavailable");
  }

  // This fires while AuthMe still runs. Afterwards nothing makes these players sign in.
  @EventHandler
  public void disabled(PluginDisableEvent event) {
    var plugin = event.getPlugin();
    if (plugin.getName().equals("AuthMe")) kickUnauthenticated(plugin.getServer());
  }

  public void kickUnauthenticated(Server server) {
    for (var player : List.copyOf(server.getOnlinePlayers()))
      if (!auth.authenticated(player)) kick(player, "invite.unavailable");
  }

  @EventHandler
  public void click(PlayerCustomClickEvent event) {
    if (!SUBMIT.equals(event.getIdentifier())) return;
    var response = event.getDialogResponseView();
    sessions.answer(
        event.getCommonConnection(), response == null ? null : response.getText("code"));
  }

  @EventHandler
  public void closed(PlayerConnectionCloseEvent event) {
    sessions.closed();
  }

  @EventHandler
  public void quit(PlayerQuitEvent event) {
    var player = event.getPlayer();
    sessions.quit(player.getUniqueId(), player.getConnection().getAddress());
  }

  private Component refusal(String reason, Locale locale, Supplier<String> name) {
    return messages.render(
        reason, locale, reason.equals("invite.required") ? Map.of("player", name.get()) : Map.of());
  }

  private void kick(Player player, String reason) {
    if (player.isOnline()) player.kick(refusal(reason, player.locale(), player::getName));
  }

  public void registered(Player player) {
    sessions.registered(
        player.getUniqueId(),
        player.isOnline() ? player.getConnection().getAddress() : null,
        reason -> kick(player, reason),
        () -> auth.unregister(player));
  }

  public void login(Player player) {
    if (!player.isOnline()) return;
    String result =
        sessions.login(
            player.getUniqueId(),
            player.getConnection().getAddress(),
            auth.authenticated(player),
            reason -> kick(player, reason));
    if ("invite.accepted".equals(result))
      player.sendMessage(
          messages.render(result, player.locale(), Map.of("player", player.getName())));
  }
}
