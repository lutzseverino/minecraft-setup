package com.lutzseverino.minecraftadmission.platform.bukkit;

import com.lutzseverino.minecraftadmission.application.Admission;
import com.lutzseverino.minecraftadmission.domain.Records.Person;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.Server;

public record Whitelist(Server server, Messages messages) implements Admission.Players {
  public List<Person> entries() {
    return server.getWhitelistedPlayers().stream()
        .map(p -> new Person(p.getUniqueId(), Objects.requireNonNullElse(p.getName(), "unknown")))
        .toList();
  }

  /** Empties the whitelist when no audit can be saved, leaving the log as its only record. */
  public void empty(Logger log) {
    for (var player : entries()) {
      log.warning("Removing " + player.name() + " (" + player.id() + ") from the whitelist.");
      removeFromWhitelist(player);
    }
  }

  @Override
  public void removeFromWhitelist(Person player) {
    var entry = server.getOfflinePlayer(player.id());
    entry.setWhitelisted(false);
    // Paper only logs a failed save, so read the file back before trusting the removal.
    server.reloadWhitelist();
    if (entry.isWhitelisted()) throw new IllegalStateException("Could not remove " + player.name());
  }

  @Override
  public void kick(Person member) {
    var player = server.getPlayer(member.id());
    if (player != null)
      player.kick(messages.render("invite.membership-revoked", player.locale(), Map.of()));
  }
}
