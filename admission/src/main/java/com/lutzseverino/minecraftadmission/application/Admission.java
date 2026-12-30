package com.lutzseverino.minecraftadmission.application;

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

  public interface Mirror {
    void add(Person member);

    void remove(Person player);

    void kick(Person player);
  }

  private final Store store;
  private final Mirror mirror;
  private final LongSupplier clock;
  // Only the server thread writes. Login and configuration read immutable snapshots.
  private volatile Records records;

  public Admission(Records initial, Store store, Mirror mirror, LongSupplier clock) {
    this.store = store;
    this.mirror = mirror;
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

  public void reconcile(Collection<Person> whitelist) throws IOException {
    var change = new Change();
    var missing = new HashSet<>(records.members().keySet());
    var extra = new ArrayList<Person>();
    for (var player : whitelist) {
      var member = records.members().get(player.id());
      if (member != null && member.player().equals(player)) {
        missing.remove(player.id());
        continue;
      }
      extra.add(player);
      change.record("whitelist-removed", Records.CONSOLE, player, null);
    }
    if (!extra.isEmpty()) change.commit();
    extra.forEach(mirror::remove);
    for (var id : missing) mirror.add(records.members().get(id).player());
  }

  void revoke(Person player, Person actor) throws IOException {
    var change = new Change();
    change.end(player, actor);
    change.record("revoked", actor, player, null);
    change.commit();
    eject(player);
  }

  private void eject(Person player) {
    mirror.remove(player);
    mirror.kick(player);
  }

  String login(UUID id, Invitation proof) {
    String denied = refusal(id);
    if (denied != null) return denied;
    if (records.members().containsKey(id)) return null;
    if (proof == null || records.invitations().get(id) != proof) return "invite.required";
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
    if (source != null) eject(source);
    mirror.add(player);
    return "invite.accepted";
  }
}
