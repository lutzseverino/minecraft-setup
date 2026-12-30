package com.lutzseverino.minecraftsetup.platform.bukkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.lutzseverino.minecraftsetup.application.ChallengeIssuer;
import com.lutzseverino.minecraftsetup.application.ComplianceRepository;
import com.lutzseverino.minecraftsetup.application.LoginGateService;
import com.lutzseverino.minecraftsetup.config.SetupPublisherSettings.MessageSettings;
import com.lutzseverino.minecraftsetup.domain.ChallengeCode;
import com.lutzseverino.minecraftsetup.domain.ComplianceRecord;
import com.lutzseverino.minecraftsetup.domain.FailurePolicy;
import com.lutzseverino.minecraftsetup.domain.GateMode;
import com.lutzseverino.minecraftsetup.domain.ManifestFingerprint;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.ManifestSnapshot;
import com.lutzseverino.minecraftsetup.domain.ProfileId;
import com.lutzseverino.minecraftsetup.domain.SetupCompliancePolicy;
import com.lutzseverino.minecraftsetup.infrastructure.persistence.InMemoryChallengeRepository;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

class AuthMeLoginListenerTest {
  private boolean connected = true;
  private boolean running = true;
  private boolean confirmed;
  private boolean bypass;
  private int reads;
  private int issued;
  private final List<String> messages = new ArrayList<>();
  private final UUID id = UUID.randomUUID();
  private final Player player =
      (Player)
          Proxy.newProxyInstance(
              Player.class.getClassLoader(),
              new Class<?>[] {Player.class},
              (proxy, method, args) ->
                  switch (method.getName()) {
                    case "isOnline" -> connected;
                    case "getUniqueId" -> id;
                    case "locale" -> Locale.ENGLISH;
                    case "hasPermission" -> {
                      assertEquals("minecraftsetup.bypass", args[0]);
                      reads++;
                      yield bypass;
                    }
                    case "kick", "sendMessage" -> {
                      messages.add(
                          method.getName()
                              + " "
                              + PlainTextComponentSerializer.plainText()
                                  .serialize((Component) args[0]));
                      yield null;
                    }
                    default -> throw new AssertionError(method);
                  });

  private AuthMeLoginListener listener(GateMode mode) {
    Clock clock = Clock.systemUTC();
    ChallengeIssuer issuer =
        new ChallengeIssuer(
            new InMemoryChallengeRepository(clock, 10),
            () -> {
              issued++;
              return new ChallengeCode("0123456789ABCDEF");
            },
            clock,
            Duration.ofMinutes(10));
    var manifest =
        new ManifestGeneration(
            new ManifestSnapshot(
                new ManifestFingerprint("msm-v1-sha256:" + "a".repeat(64)),
                Set.of(new ProfileId("standard")),
                new byte[0]));
    var gate =
        new LoginGateService(
            new SetupCompliancePolicy(mode, FailurePolicy.ALLOW),
            () -> manifest,
            new ComplianceRepository() {
              public Optional<ComplianceRecord> find(UUID playerId) {
                return Optional.empty();
              }

              public void save(ComplianceRecord record) {
                fail();
              }
            },
            issuer);
    return new AuthMeLoginListener(
        new AuthMeLoginListener.Confirmation() {
          public boolean enabled() {
            return running;
          }

          public boolean authenticated(Player candidate) {
            assertSame(player, candidate);
            return confirmed;
          }
        },
        gate,
        "minecraftsetup.bypass",
        LoginMessageRenderer.miniMessage(
            new MessageSettings("Setup {code}", "Update {code}", "Unavailable")),
        Logger.getAnonymousLogger());
  }

  @Test
  void onlyConfirmedConnectionsReachPermissionAndIssuance() {
    var listener = listener(GateMode.ENFORCE);
    listener.login(player);
    confirmed = true;
    connected = false;
    listener.login(player);
    assertEquals(0, reads);
    assertEquals(0, issued);
    connected = true;
    bypass = true;
    listener.login(player);
    assertEquals(0, issued);
    bypass = false;
    listener.login(player);
    assertEquals(2, reads);
    assertEquals(1, issued);
    assertEquals(List.of("kick Setup 0123-4567-89AB-CDEF"), messages);
  }

  @Test
  void advisorySendsChatOnlyAfterAuthentication() {
    var listener = listener(GateMode.ADVISORY);
    listener.login(player);
    confirmed = true;
    listener.login(player);
    assertEquals(List.of("sendMessage Setup 0123-4567-89AB-CDEF"), messages);
  }

  @Test
  void stoppedAuthMeRefusesNewConnections() {
    var listener = listener(GateMode.ENFORCE);
    var join = new PlayerJoinEvent(player, Component.empty());
    assertEquals(AsyncPlayerPreLoginEvent.Result.ALLOWED, connect(listener).getLoginResult());
    listener.join(join);
    assertEquals(List.of(), messages);

    running = false;
    bypass = true;
    var refused = connect(listener);
    assertEquals(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, refused.getLoginResult());
    assertEquals(Component.text("Unavailable"), refused.kickMessage());
    listener.join(join);
    assertEquals(List.of("kick Unavailable"), messages);
  }

  @Test
  void stoppingAuthMeKicksOnlyPlayersWhoHaveNotSignedIn() {
    var listener = listener(GateMode.ENFORCE);
    var server = stub(Server.class, Map.of("getOnlinePlayers", List.of(player)));
    confirmed = true;
    listener.kickUnauthenticated(server);
    assertEquals(List.of(), messages);
    confirmed = false;
    listener.kickUnauthenticated(server);
    assertEquals(List.of("kick Unavailable"), messages);
  }

  private AsyncPlayerPreLoginEvent connect(AuthMeLoginListener listener) {
    var address = InetAddress.getLoopbackAddress();
    var profile = stub(PlayerProfile.class, Map.of());
    var event = new AsyncPlayerPreLoginEvent("Alex", address, address, id, profile, "localhost");
    listener.connect(event);
    return event;
  }

  private static <T> T stub(Class<T> type, Map<String, Object> results) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) -> results.get(method.getName())));
  }

  @Test
  void missingDisabledAndIncompatibleAuthMeRefuseStartup() {
    for (String state : List.of("missing", "disabled", "incompatible")) {
      var plugin =
          (Plugin)
              Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {Plugin.class},
                  (proxy, method, args) -> state.equals("incompatible"));
      var manager =
          (PluginManager)
              Proxy.newProxyInstance(
                  getClass().getClassLoader(),
                  new Class<?>[] {PluginManager.class},
                  (proxy, method, args) -> {
                    assertEquals("getPlugin", method.getName());
                    assertEquals("AuthMe", args[0]);
                    return state.equals("missing") ? null : plugin;
                  });
      var failure =
          assertThrows(IllegalArgumentException.class, () -> new AuthMeAdapter(manager), state);
      assertTrue(failure.getMessage().contains("AuthMe"));
    }
  }
}
