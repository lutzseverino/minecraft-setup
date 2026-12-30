package com.lutzseverino.minecraftadmission.application;

import com.lutzseverino.minecraftadmission.domain.Code;
import com.lutzseverino.minecraftadmission.domain.Records.Invitation;
import java.net.SocketAddress;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public final class Sessions {
  private final Admission admission;
  private final Duration timeout;
  private final Map<Object, CompletableFuture<String>> prompts =
      Collections.synchronizedMap(new IdentityHashMap<>());

  // Paper changes connection wrappers between configuration and play. Keep the full
  // remote socket (including port), and never reuse a proof from a closed connection.
  private record Key(UUID id, SocketAddress address) {}

  private record Proof(Invitation invitation, BooleanSupplier connected) {}

  private final Map<Key, Proof> proofs = new ConcurrentHashMap<>();

  // Only the main thread handles AuthMe and quit. A close event can discard a
  // disconnected proof before quit, but must leave its account for quit to clean up.
  private final Map<Key, Runnable> registrations = new HashMap<>();

  public Sessions(Admission admission) {
    this(admission, Duration.ofMinutes(2));
  }

  public Sessions(Admission admission, Duration timeout) {
    this.admission = admission;
    this.timeout = timeout;
  }

  public String configure(
      UUID id, SocketAddress address, Object connection, BooleanSupplier connected, Runnable show) {
    var key = new Key(id, address);
    proofs.remove(key);
    var state = admission.snapshot();
    if (state.members().containsKey(id)) return null;
    var invitation = state.invitations().get(id);
    if (invitation == null) return "invite.required";
    if (!invitation.live(admission.now())) return "invite.expired";
    var answer = new CompletableFuture<String>();
    prompts.put(connection, answer);
    try {
      show.run();
      long deadline = System.nanoTime() + timeout.toNanos();
      while (connected.getAsBoolean()) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) break;
        try {
          var input =
              answer.get(
                  Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(100)), TimeUnit.NANOSECONDS);
          if (!Code.matches(invitation.digest(), input)) break;
          proofs.put(key, new Proof(invitation, connected));
          if (!connected.getAsBoolean()) closed();
          return null;
        } catch (TimeoutException waiting) {
          // Paper's close event has no connection identity, so also poll this connection.
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (ExecutionException e) {
      return "invite.unavailable";
    } finally {
      prompts.remove(connection);
    }
    return "invite.code-invalid";
  }

  public void answer(Object connection, String input) {
    var prompt = prompts.get(connection);
    if (prompt != null) prompt.complete(input);
  }

  public void closed() {
    proofs.values().removeIf(p -> !p.connected().getAsBoolean());
  }

  private static Invitation usable(Proof proof) {
    return proof != null && proof.connected().getAsBoolean() ? proof.invitation() : null;
  }

  public void registered(
      UUID id, SocketAddress address, Consumer<String> kick, Runnable unregister) {
    if (admission.snapshot().members().containsKey(id)) return;
    var key = new Key(id, address);
    String denied = admission.proofRefusal(id, usable(proofs.get(key)));
    if (denied == null) {
      registrations.put(key, unregister);
      return;
    }
    proofs.remove(key);
    if (address != null) kick.accept(denied);
    finish(id, unregister);
  }

  public void quit(UUID id, SocketAddress address) {
    var key = new Key(id, address);
    proofs.remove(key);
    finish(id, registrations.remove(key));
  }

  private void finish(UUID id, Runnable unregister) {
    if (unregister != null && !admission.snapshot().members().containsKey(id)) unregister.run();
  }

  public String login(
      UUID id, SocketAddress address, boolean authenticated, Consumer<String> kick) {
    var key = new Key(id, address);
    var proof = proofs.remove(key);
    var unregister = registrations.remove(key);
    String result = authenticated ? admission.login(id, usable(proof)) : "invite.required";
    if (result != null && !result.equals("invite.accepted")) kick.accept(result);
    finish(id, unregister);
    return result;
  }
}
