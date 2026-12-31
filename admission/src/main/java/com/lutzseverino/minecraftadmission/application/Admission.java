package com.lutzseverino.minecraftadmission.application;

import com.lutzseverino.minecraftadmission.domain.Code;
import com.lutzseverino.minecraftadmission.domain.Records;
import com.lutzseverino.minecraftadmission.domain.Records.*;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.function.LongSupplier;

public final class Admission {
  public interface Store {
    void save(Records records) throws IOException;
  }

  public interface Players {
    void removeFromWhitelist(Person player);

    void kick(Person player);
  }

  private final Store store;
  private final Players players;
  private final LongSupplier clock;
  // Only the server thread writes. Login and configuration read immutable snapshots.
  private volatile Records records;

  public Admission(Records initial, Store store, Players players, LongSupplier clock) {
    this.store = store;
    this.players = players;
    this.clock = clock;
    this.records = initial;
    var names = new HashSet<String>();
    for (var member : initial.members().values()) names.add(member.player().folded());
    for (var invitation : initial.invitations().values()) {
      if (!invitation.live(now())) continue;
      var source = invitation.source();
      if (!names.add(invitation.player().folded())
          || source != null
              && (!initial.members().containsKey(source.id())
                  || !source.equals(initial.members().get(source.id()).player())))
        throw new IllegalArgumentException("Conflicting admission records");
    }
  }

  long now() {
    return clock.getAsLong();
  }

  Records snapshot() {
    return records;
  }

  public String refusal(UUID id) {
    var state = records;
    if (state.members().containsKey(id)) return null;
    var invitation = state.invitations().get(id);
    if (invitation == null) return "invite.required";
    return invitation.live(now()) ? null : "invite.expired";
  }

  /** The ID of the player a live code invites, "expired" or "unknown". */
  public String invited(String code) {
    for (var invitation : records.invitations().values()) {
      if (Code.matches(invitation.digest(), code))
        return invitation.live(now()) ? invitation.player().id().toString() : "expired";
    }
    return "unknown";
  }

  // Stage all changes, including the audit, before publishing any side effects.
  final class Change {
    final Map<UUID, Invitation> invitations = new LinkedHashMap<>(records.invitations());
    final Map<UUID, Membership> members = new LinkedHashMap<>(records.members());
    final List<Audit> audit = new ArrayList<>(records.audit());

    void record(String action, Person actor, Person player, Person other) {
      audit.add(new Audit(Instant.ofEpochMilli(now()).toString(), action, actor, player, other));
    }

    void end(Person member, Person actor) {
      members.remove(member.id());
      for (var pending : List.copyOf(invitations.values())) {
        if (member.equals(pending.source()) && pending.live(now())) {
          invitations.remove(pending.player().id());
          record("cancelled", actor, pending.player(), member);
        }
      }
    }

    void commit() throws IOException {
      var next = new Records(1, invitations, members, audit);
      store.save(next);
      records = next;
    }
  }

  public void clearWhitelist(Collection<Person> entries) throws IOException {
    if (entries.isEmpty()) return;
    var change = new Change();
    for (var player : entries) change.record("whitelist-removed", Records.CONSOLE, player, null);
    change.commit();
    entries.forEach(players::removeFromWhitelist);
  }

  void revoke(Person player, Person actor) throws IOException {
    var change = new Change();
    change.end(player, actor);
    change.record("revoked", actor, player, null);
    change.commit();
    players.kick(player);
  }

  String proofRefusal(UUID id, Invitation proof) {
    String denied = refusal(id);
    if (denied != null) return denied;
    return proof != null && records.invitations().get(id) == proof ? null : "invite.required";
  }

  String login(UUID id, Invitation proof) {
    if (records.members().containsKey(id)) return null;
    String denied = proofRefusal(id, proof);
    if (denied != null) return denied;
    var change = new Change();
    change.invitations.remove(id);
    var player = proof.player();
    var source = proof.source();
    if (source == null) {
      change.members.put(id, new Membership(player, proof.inviter(), now()));
      change.record("accepted", player, player, null);
    } else {
      var original = change.members.get(source.id());
      if (original == null) return "invite.required";
      change.end(source, player);
      change.members.put(id, new Membership(player, original.inviter(), original.since()));
      change.record("recovered", player, player, source);
    }
    try {
      change.commit();
    } catch (IOException e) {
      return "invite.unavailable";
    }
    if (source != null) players.kick(source);
    return "invite.accepted";
  }
}
