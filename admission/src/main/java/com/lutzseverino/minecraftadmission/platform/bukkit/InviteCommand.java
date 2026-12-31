package com.lutzseverino.minecraftadmission.platform.bukkit;

import com.lutzseverino.minecraftadmission.application.Commands;
import com.lutzseverino.minecraftadmission.domain.Code;
import com.lutzseverino.minecraftadmission.domain.Records.Person;
import java.util.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

public record InviteCommand(Commands commands, AuthMeAdapter auth, Messages messages)
    implements TabExecutor {
  private Commands.Access access(CommandSender sender) {
    if (sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender)
      return Commands.Access.console();
    if (sender instanceof Player player)
      return new Commands.Access(
          new Person(player.getUniqueId(), player.getName()),
          auth.authenticated(player),
          player.hasPermission("minecraftadmission.invitation.issue"),
          player.hasPermission("minecraftadmission.invitation.manage"));
    return null;
  }

  @Override
  public List<String> onTabComplete(
      CommandSender sender, Command command, String alias, String[] args) {
    var access = access(sender);
    return access == null ? List.of() : commands.complete(access, args);
  }

  @Override
  public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
    var access = access(sender);
    if (access == null) return true;
    Locale locale = sender instanceof Player player ? player.locale() : null;
    return commands.execute(
        access,
        new Commands.Reply() {
          @Override
          public void send(String key, Map<String, Object> arguments) {
            sender.sendMessage(messages.render(key, locale, arguments));
          }

          @Override
          public void code(Person player, Code secret) {
            sender.sendMessage(messages.code(locale, player, secret, !(sender instanceof Player)));
          }
        },
        args);
  }
}
