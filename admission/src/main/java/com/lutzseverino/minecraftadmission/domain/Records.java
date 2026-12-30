package com.lutzseverino.minecraftadmission.domain;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

public record Records(
    int schemaVersion,
    Map<UUID, Invitation> invitations,
    Map<UUID, Membership> members,
    List<Audit> audit) {
  public static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
  public static final Person CONSOLE = new Person(new UUID(0, 0), "console");

  public record Person(UUID id, String name) {
    public Person {
      Objects.requireNonNull(id);
      if (name.isBlank()) throw new IllegalArgumentException("Empty player name");
    }

    public static Person offline(String name) {
      return new Person(
          UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)), name);
    }

    public String folded() {
      return name.toLowerCase(Locale.ROOT);
    }

    private void validate() {
      if (!NAME.matcher(name).matches() || !equals(offline(name)))
        throw new IllegalArgumentException("Invalid offline player");
    }
  }

  public record Invitation(
      Person player, Person inviter, long expires, String digest, Person source) {
    public Invitation {
      if (!digest.matches("[a-f0-9]{64}") || expires <= 0)
        throw new IllegalArgumentException("Invalid invitation");
      if (!CONSOLE.equals(inviter)) inviter.validate();
      if (source != null) source.validate();
    }

    public boolean live(long now) {
      return expires > now;
    }
  }

  public record Membership(Person player, Person inviter, long since) {
    public Membership {
      if (!CONSOLE.equals(inviter)) inviter.validate();
      if (since < 0) throw new IllegalArgumentException("Invalid membership date");
    }
  }

  public record Audit(String time, String action, Person actor, Person player, Person other) {
    public Audit {
      Instant.parse(time);
      Objects.requireNonNull(player);
      if (!CONSOLE.equals(actor)) actor.validate();
      if (!Set.of(
              "issued",
              "cancelled",
              "accepted",
              "revoked",
              "recovery-issued",
              "recovered",
              "whitelist-removed")
          .contains(action)) throw new IllegalArgumentException("Unknown audit action");
      if (!action.equals("whitelist-removed")) player.validate();
      if (action.startsWith("recover")) Objects.requireNonNull(other);
      if (other != null) other.validate();
    }
  }

  public static Records empty() {
    return new Records(1, Map.of(), Map.of(), List.of());
  }

  public Records {
    if (schemaVersion != 1)
      throw new IllegalArgumentException("Unsupported admission schema version");
    invitations = Map.copyOf(invitations);
    members = Map.copyOf(members);
    audit = List.copyOf(audit);
    var names = new HashSet<String>();
    for (var entry : members.entrySet()) {
      var player = entry.getValue().player();
      player.validate();
      if (!entry.getKey().equals(player.id()) || !names.add(player.folded()))
        throw new IllegalArgumentException("Invalid or duplicate membership");
    }
    for (var entry : invitations.entrySet()) {
      var invitation = entry.getValue();
      var player = invitation.player();
      player.validate();
      if (!entry.getKey().equals(player.id()) || members.containsKey(player.id()))
        throw new IllegalArgumentException("Invalid invitation subject");
    }
  }
}
