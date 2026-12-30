package com.lutzseverino.minecraftadmission.application;

import com.lutzseverino.minecraftadmission.domain.Code;
import com.lutzseverino.minecraftadmission.domain.Records.Invitation;
import java.net.SocketAddress;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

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

  public void quit(UUID id, SocketAddress address) {
    proofs.remove(new Key(id, address));
  }

  public String login(UUID id, SocketAddress address, boolean authenticated) {
    var proof = proofs.remove(new Key(id, address));
    if (!authenticated) return "invite.required";
    return admission.login(
        id, proof != null && proof.connected().getAsBoolean() ? proof.invitation() : null);
  }
}
