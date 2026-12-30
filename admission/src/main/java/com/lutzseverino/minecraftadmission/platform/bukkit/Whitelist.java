package com.lutzseverino.minecraftadmission.platform.bukkit;

import com.lutzseverino.minecraftadmission.application.Admission;
import com.lutzseverino.minecraftadmission.domain.Records.Person;
import java.util.*;
import org.bukkit.Server;

public record Whitelist(Server server, Messages messages) implements Admission.Mirror {
  public List<Person> entries() {
    return server.getWhitelistedPlayers().stream()
        .map(p -> new Person(p.getUniqueId(), Objects.requireNonNullElse(p.getName(), "unknown")))
        .toList();
  }

  @Override
  public void add(Person member) {
    // On an offline server a name lookup constructs a named profile even without player data.
    var player = server.getOfflinePlayer(member.name());
    if (!player.getUniqueId().equals(member.id()) || !member.name().equals(player.getName()))
      throw new IllegalStateException("Whitelist profile mismatch for " + member.name());
    player.setWhitelisted(true);
  }

  @Override
  public void remove(Person player) {
    server.getOfflinePlayer(player.id()).setWhitelisted(false);
  }

  @Override
  public void kick(Person member) {
    var player = server.getPlayer(member.id());
    if (player != null)
      player.kick(messages.render("invite.membership-revoked", player.locale(), Map.of()));
  }
}
