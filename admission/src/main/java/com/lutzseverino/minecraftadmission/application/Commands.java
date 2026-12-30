package com.lutzseverino.minecraftadmission.application;

import com.lutzseverino.minecraftadmission.domain.Code;
import com.lutzseverino.minecraftadmission.domain.Records;
import com.lutzseverino.minecraftadmission.domain.Records.*;
import java.io.IOException;
import java.time.Duration;
import java.util.*;

public final class Commands {
  public interface Reply {
    void send(String key, Map<String, Object> arguments);

    void code(Person player, Code secret);
  }

  public record Access(Person actor, boolean authenticated, boolean issue, boolean manage) {
    public static Access console() {
      return new Access(Records.CONSOLE, true, true, true);
    }

    private List<String> actions() {
      if (!authenticated) return List.of();
      if (manage) return List.of("create", "cancel", "list", "revoke", "recover");
      return issue ? List.of("create", "cancel", "list") : List.of();
    }

    private boolean sees(Invitation invitation) {
      return manage || invitation.inviter().id().equals(actor.id());
    }
  }

  private final Admission admission;

  public Commands(Admission admission) {
    this.admission = admission;
  }

  public List<String> complete(Access sender, String... args) {
    if (args.length == 0) return List.of();
    String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
    if (args.length == 1)
      return sender.actions().stream().filter(a -> a.startsWith(prefix)).toList();
    if (args.length != 2 || !sender.actions().contains(args[0])) return List.of();
    var state = admission.snapshot();
    var names =
        switch (args[0]) {
          case "cancel" ->
              state.invitations().values().stream()
                  .filter(i -> i.live(admission.now()) && sender.sees(i))
                  .map(Invitation::player);
          case "revoke", "recover" -> state.members().values().stream().map(Membership::player);
          default -> java.util.stream.Stream.<Person>empty();
        };
    return names.filter(p -> p.folded().startsWith(prefix)).map(Person::name).sorted().toList();
  }

  public boolean execute(Access sender, Reply reply, String... args) {
    var allowed = sender.actions();
    if (allowed.isEmpty()) return true;
    if (args.length == 0 || !allowed.contains(args[0])) return false;
    String action = args[0];
    int expected =
        switch (action) {
          case "list" -> 1;
          case "recover" -> 3;
          default -> 2;
        };
    if (args.length != expected) return false;
    for (int i = 1; i < args.length; i++) {
      if (!Records.NAME.matcher(args[i]).matches()) {
        reply.send("invite.name-invalid", Map.of("player", args[i]));
        return true;
      }
    }
    if (action.equals("list")) {
      list(sender, reply);
      return true;
    }
    var player = Person.offline(args[1]);
    var state = admission.snapshot();
    try {
      switch (action) {
        case "create" -> issue(sender, reply, player, null);
        case "cancel" -> {
          var invitation = state.invitations().get(player.id());
          if (invitation == null || !invitation.live(admission.now()) || !sender.sees(invitation)) {
            reply.send("invite.not-found", Map.of("player", player.name()));
          } else {
            var change = admission.new Change();
            change.invitations.remove(player.id());
            change.record("cancelled", sender.actor(), player, invitation.source());
            change.commit();
            reply.send("invite.cancelled", Map.of("player", player.name()));
          }
        }
        case "recover", "revoke" -> {
          if (!state.members().containsKey(player.id())) {
            reply.send("invite.not-member", Map.of("player", player.name()));
          } else if (action.equals("recover"))
            issue(sender, reply, Person.offline(args[2]), player);
          else {
            admission.revoke(player, sender.actor());
            reply.send("invite.revoked", Map.of("player", player.name()));
          }
        }
        default -> throw new IllegalStateException();
      }
    } catch (IOException error) {
      reply.send("common.unexpected-error", Map.of());
    }
    return true;
  }

  private void issue(Access sender, Reply reply, Person target, Person source) throws IOException {
    var state = admission.snapshot();
    long now = admission.now();
    if (state.members().values().stream()
        .anyMatch(m -> m.player().name().equalsIgnoreCase(target.name()))) {
      reply.send("invite.already-member", Map.of("player", target.name()));
      return;
    }
    if (state.invitations().values().stream()
        .anyMatch(i -> i.live(now) && i.player().name().equalsIgnoreCase(target.name()))) {
      reply.send("invite.already-pending", Map.of("player", target.name()));
      return;
    }
    var code = Code.generate();
    var expires = now + Duration.ofDays(7).toMillis();
    var change = admission.new Change();
    change.invitations.put(
        target.id(), new Invitation(target, sender.actor(), expires, code.digest(), source));
    change.record(source == null ? "issued" : "recovery-issued", sender.actor(), target, source);
    change.commit();
    if (source == null)
      reply.send("invite.issued", Map.of("player", target.name(), "expires", expires));
    else
      reply.send(
          "invite.recovery-issued",
          Map.of("player", source.name(), "new", target.name(), "expires", expires));
    reply.code(target, code);
  }

  private void list(Access sender, Reply reply) {
    var state = admission.snapshot();
    boolean empty = true;
    for (var invitation : state.invitations().values()) {
      if (!invitation.live(admission.now()) || !sender.sees(invitation)) continue;
      empty = false;
      reply.send(
          "invite.list-pending",
          Map.of(
              "player",
              invitation.player().name(),
              "inviter",
              invitation.inviter().name(),
              "expires",
              invitation.expires()));
    }
    if (sender.manage())
      for (var member : state.members().values()) {
        empty = false;
        reply.send(
            "invite.list-member",
            Map.of(
                "player",
                member.player().name(),
                "inviter",
                member.inviter().name(),
                "since",
                member.since()));
      }
    if (empty) reply.send("invite.list-empty", Map.of());
  }
}
