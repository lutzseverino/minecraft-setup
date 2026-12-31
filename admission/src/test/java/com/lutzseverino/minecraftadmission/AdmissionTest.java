package com.lutzseverino.minecraftadmission;

import static org.junit.jupiter.api.Assertions.*;

import com.destroystokyo.paper.event.profile.ProfileWhitelistVerifyEvent;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.lutzseverino.minecraftadmission.application.*;
import com.lutzseverino.minecraftadmission.bootstrap.MinecraftAdmissionPlugin;
import com.lutzseverino.minecraftadmission.bootstrap.MinecraftAdmissionPlugin.Refusal;
import com.lutzseverino.minecraftadmission.domain.*;
import com.lutzseverino.minecraftadmission.domain.Records.*;
import com.lutzseverino.minecraftadmission.infrastructure.MessageCatalogReader;
import com.lutzseverino.minecraftadmission.infrastructure.RecordFile;
import com.lutzseverino.minecraftadmission.platform.bukkit.AdmissionListener;
import com.lutzseverino.minecraftadmission.platform.bukkit.Messages;
import com.lutzseverino.minecraftadmission.platform.bukkit.Whitelist;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.logging.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdmissionTest implements Admission.Players, Commands.Reply {
  final Person alex = Person.offline("Alex");
  final Set<Person> whitelist = new HashSet<>();
  final List<Person> kicked = new ArrayList<>();
  Records saved = Records.empty();
  boolean fail;
  long now = 1700000000000L;
  Admission service =
      new Admission(
          saved,
          next -> {
            if (fail) throw new IOException();
            saved = next;
          },
          this,
          () -> now);
  Commands commands = new Commands(service);
  Sessions sessions = new Sessions(service);
  Commands.Access console = Commands.Access.console();
  String code;
  List<String> messages = new ArrayList<>();
  Map<String, Object> arguments;

  public void removeFromWhitelist(Person p) {
    whitelist.remove(p);
  }

  public void kick(Person p) {
    kicked.add(p);
  }

  public void send(String key, Map<String, Object> args) {
    messages.add(key);
    arguments = args;
  }

  public void code(Person p, Code secret) {
    code = secret.display();
  }

  String run(Commands.Access sender, String line) {
    messages.clear();
    commands.execute(sender, this, line.split(" "));
    return messages.getLast();
  }

  String create() {
    assertEquals("invite.issued", run(console, "create Alex"));
    return code;
  }

  final InetSocketAddress socket = new InetSocketAddress("127.0.0.1", 10001);

  String configure(InetSocketAddress connection, String input) {
    return sessions.configure(
        alex.id(), connection, connection, () -> true, () -> sessions.answer(connection, input));
  }

  final List<String> events = new ArrayList<>();

  String login(Person player, InetSocketAddress address, boolean authenticated) {
    return sessions.login(player.id(), address, authenticated, events::add);
  }

  void registered(Person player, InetSocketAddress address) {
    sessions.registered(player.id(), address, () -> events.add("unregister " + player.name()));
  }

  String login() {
    return login(alex, socket, true);
  }

  @Test
  void onlyConfirmedLoginCanConvertProofToMembership() {
    assertEquals("invite.required", service.refusal(alex.id()));
    var secret = create();
    assertNull(service.refusal(alex.id()));
    assertEquals("invite.required", login());
    assertEquals("invite.code-invalid", configure(socket, "wrong"));
    assertNull(configure(socket, secret));
    assertTrue(whitelist.isEmpty());
    assertTrue(saved.members().isEmpty());
    assertEquals("invite.required", login(alex, socket, false));
    assertNull(configure(socket, secret));
    assertEquals("invite.accepted", login());
    assertTrue(saved.invitations().isEmpty());
    assertTrue(whitelist.isEmpty());
    assertNull(service.refusal(alex.id()));
    assertNull(login());
  }

  @Test
  void onlyTheRegisteringConnectionCanLoseItsNewAccount() {
    var other = new InetSocketAddress("127.0.0.1", 10002);
    var secret = create();
    assertNull(configure(socket, secret));
    registered(alex, socket);
    assertNull(configure(other, secret));
    sessions.quit(alex.id(), other);
    assertTrue(events.isEmpty());
    assertEquals("invite.required", login(alex, socket, false));
    assertEquals(List.of("invite.required", "unregister Alex"), events);
  }

  @Test
  void cancellationAfterRegistrationKicksBeforeUnregisteringOnce() {
    assertNull(configure(socket, create()));
    registered(alex, socket);
    assertTrue(events.isEmpty());
    run(console, "cancel Alex");
    assertEquals("invite.required", login());
    sessions.quit(alex.id(), socket);
    assertEquals(List.of("invite.required", "unregister Alex"), events);
  }

  @Test
  void registrationAfterCancellationIsRefusedOnlyOnceAuthMeHasSignedThePlayerIn() {
    assertNull(configure(socket, create()));
    run(console, "cancel Alex");
    create();
    registered(alex, socket);
    assertTrue(events.isEmpty());
    assertEquals("invite.required", login());
    assertEquals(List.of("invite.required", "unregister Alex"), events);
    assertTrue(saved.invitations().containsKey(alex.id()));
  }

  @Test
  void lateRegistrationAfterRefusedLoginIsRemovedOffline() {
    assertNull(configure(socket, create()));
    run(console, "cancel Alex");
    assertEquals("invite.required", login());
    sessions.quit(alex.id(), socket);
    registered(alex, null);
    assertEquals(List.of("invite.required", "unregister Alex"), events);
  }

  @Test
  void refusalLeavesAnExistingAccountAlone() {
    member();
    run(console, "revoke Alex");
    assertNull(configure(socket, create()));
    run(console, "cancel Alex");
    assertEquals("invite.required", login());
    sessions.quit(alex.id(), socket);
    assertEquals(List.of("invite.required"), events);
  }

  @Test
  void quitCleansUpEvenIfCloseRanFirstAndTheCodeCanBeUsedAgain() {
    var secret = create();
    var open = new AtomicBoolean(true);
    assertNull(
        sessions.configure(
            alex.id(), socket, socket, open::get, () -> sessions.answer(socket, secret)));
    registered(alex, socket);
    open.set(false);
    sessions.closed();
    sessions.quit(alex.id(), socket);
    assertEquals(List.of("unregister Alex"), events);
    assertNull(configure(socket, secret));
    registered(alex, socket);
    assertEquals("invite.accepted", login());
    sessions.quit(alex.id(), socket);
    assertEquals(List.of("unregister Alex"), events);
  }

  @Test
  void acceptanceProtectsTheAccountFromLateRegistrationAndAnotherConnectionsQuit() {
    var secret = create();
    var other = new InetSocketAddress("127.0.0.1", 10002);
    assertNull(configure(socket, secret));
    assertNull(configure(other, secret));
    registered(alex, other);
    assertEquals("invite.accepted", login());
    sessions.quit(alex.id(), other);
    sessions.quit(alex.id(), socket);
    registered(alex, null);
    assertTrue(events.isEmpty());
  }

  @Test
  void aCodeNamesItsPlayerWithoutUsingTheInvitation() {
    assertEquals("unknown", service.invited("00000-00000-00000-00000"));
    var secret = create();
    var before = saved;
    for (var typed : List.of(secret, secret, secret.toLowerCase(Locale.ROOT).replace("-", "")))
      assertEquals(alex.id().toString(), service.invited(typed));
    assertSame(before, saved);
    assertEquals("unknown", service.invited(null));
    assertEquals("unknown", service.invited("0123-4567-89AB-CDEF"));

    assertNull(configure(socket, secret));
    assertEquals(alex.id().toString(), service.invited(secret));
    assertEquals("invite.accepted", login());
    assertEquals("unknown", service.invited(secret));
  }

  @Test
  void cancelledReplacedAndExpiredCodesNameNobody() {
    var cancelled = create();
    run(console, "cancel Alex");
    assertEquals("unknown", service.invited(cancelled));
    var secret = create();
    assertEquals("unknown", service.invited(cancelled));
    now += Duration.ofDays(7).toMillis() - 1;
    assertEquals(alex.id().toString(), service.invited(secret));
    now++;
    assertEquals("expired", service.invited(secret));
    create();
    assertEquals("unknown", service.invited(secret));
  }

  @Test
  void ambiguousLettersInACodeAreReadAsDigits() {
    var invitation =
        new Invitation(alex, Records.CONSOLE, now + 1, Code.digest("00111".repeat(4)), null);
    var one =
        new Admission(
            new Records(1, Map.of(alex.id(), invitation), Map.of(), List.of()),
            next -> fail(),
            this,
            () -> now);
    assertEquals(alex.id().toString(), one.invited("OoIiL-".repeat(4)));
  }

  @Test
  void otherPluginsCanTellAFailedStartFromAnUnknownCode() throws Exception {
    // Only Paper can call JavaPlugin's constructor, so skip it. onEnable never ran either.
    var factory = Class.forName("sun.reflect.ReflectionFactory");
    var constructor =
        (Constructor<?>)
            factory
                .getMethod("newConstructorForSerialization", Class.class, Constructor.class)
                .invoke(
                    factory.getMethod("getReflectionFactory").invoke(null),
                    MinecraftAdmissionPlugin.class,
                    Object.class.getConstructor());
    var plugin = constructor.newInstance();
    var method = MinecraftAdmissionPlugin.class.getMethod("invitedPlayer", String.class);
    assertEquals(String.class, method.getReturnType());
    var secret = create();
    var failure =
        assertThrows(InvocationTargetException.class, () -> method.invoke(plugin, secret));
    assertInstanceOf(IllegalStateException.class, failure.getCause());
    assertFalse(failure.getCause().getMessage().contains(secret));

    var running = MinecraftAdmissionPlugin.class.getDeclaredField("running");
    running.setAccessible(true);
    running.set(plugin, service);
    assertEquals(alex.id().toString(), method.invoke(plugin, secret));
    assertEquals("unknown", method.invoke(plugin, "wrong"));
  }

  final Commands.Access issuer = new Commands.Access(Person.offline("Ivy"), true, true, false);
  final Commands.Access manager = new Commands.Access(Person.offline("Max"), true, false, true);

  @Test
  void expiresAtSevenDaysAndOldProofCannotConsumeAReplacement() {
    String first = create();
    assertNull(configure(socket, first));
    registered(alex, socket);
    now += Duration.ofDays(7).toMillis();
    assertEquals("invite.expired", login());
    assertEquals(List.of("invite.expired", "unregister Alex"), events);
    assertEquals("invite.expired", configure(socket, first));
    assertEquals("invite.list-empty", run(console, "list"));
    String second = create();
    assertEquals("invite.code-invalid", configure(socket, first));
    assertNull(configure(socket, second));
    assertEquals("invite.cancelled", run(console, "cancel Alex"));
    assertEquals("invite.required", login());
    assertEquals("invite.required", configure(socket, second));
    assertNull(configure(socket, create()));
    run(console, "cancel Alex");
    create();
    assertEquals("invite.required", login());
  }

  @Test
  void sameNameDoesNotSharePromptOrProof() {
    String secret = create();
    var other = new InetSocketAddress("127.0.0.1", 10002);
    assertEquals(
        "invite.code-invalid",
        sessions.configure(
            alex.id(),
            socket,
            socket,
            () -> true,
            () -> {
              sessions.answer(other, secret);
              sessions.answer(socket, "wrong");
            }));
    assertNull(configure(socket, secret));
    assertEquals("invite.required", login(alex, other, true));
    sessions.quit(alex.id(), socket);
    assertEquals("invite.required", login());
    var open = new AtomicBoolean(true);
    assertNull(
        sessions.configure(
            alex.id(), socket, socket, open::get, () -> sessions.answer(socket, secret)));
    open.set(false);
    sessions.closed();
    open.set(true);
    assertEquals("invite.required", login());
    sessions = new Sessions(service, Duration.ofMillis(1));
    assertEquals(
        "invite.code-invalid", sessions.configure(alex.id(), socket, socket, () -> true, () -> {}));
    assertEquals("invite.required", login());
  }

  @Test
  void inviterCanCorrectCapitalizationWithoutChangingWhoCanJoin() {
    assertEquals("invite.issued", run(issuer, "create alex"));
    assertEquals("invite.required", service.refusal(alex.id()));
    assertEquals("invite.already-pending", run(issuer, "create Alex"));
    assertEquals("alex", arguments.get("player"));
    assertEquals("invite.cancelled", run(issuer, "cancel Alex"));
    assertEquals("alex", arguments.get("player"));
    assertEquals(Person.offline("alex"), saved.audit().getLast().player());
    assertEquals("invite.issued", run(issuer, "create Alex"));
    assertNull(service.refusal(alex.id()));
  }

  @Test
  void commandsAndSuggestionsRespectAuthenticationAndPermissions() {
    for (var denied :
        List.of(
            new Commands.Access(alex, false, true, true),
            new Commands.Access(alex, true, false, false))) {
      assertTrue(commands.complete(denied, "").isEmpty());
      commands.execute(denied, this, "create", "Alex");
      assertTrue(saved.invitations().isEmpty());
    }
    assertEquals(List.of("create", "cancel", "list"), commands.complete(issuer, ""));
    assertEquals(5, commands.complete(manager, "").size());
    assertEquals("invite.name-invalid", run(issuer, "create a?"));
    assertEquals("invite.issued", run(manager, "create Alex"));
    assertEquals("invite.already-pending", run(issuer, "create alex"));
    assertEquals("invite.not-found", run(issuer, "cancel alex"));
    assertEquals("alex", arguments.get("player"));
    assertEquals("invite.list-empty", run(issuer, "list"));
    assertEquals("invite.issued", run(issuer, "create Betty"));
    assertEquals("invite.list-pending", run(issuer, "list"));
    assertEquals(1, messages.size());
    assertEquals(List.of("Betty"), commands.complete(issuer, "cancel", ""));
    assertEquals(List.of("Alex", "Betty"), commands.complete(manager, "cancel", ""));
    assertEquals("invite.cancelled", run(issuer, "cancel Betty"));
    run(issuer, "create Betty");
    assertEquals("invite.cancelled", run(manager, "cancel Betty"));
    assertEquals("invite.not-member", run(manager, "recover Alex Alice"));
    assertEquals("invite.not-member", run(manager, "revoke Alex"));
  }

  void member() {
    assertEquals("invite.issued", run(issuer, "create Alex"));
    assertEquals("invite.required", service.refusal(Person.offline("alex").id()));
    assertNull(configure(socket, code));
    assertEquals("invite.accepted", login());
    assertNull(
        sessions.configure(alex.id(), socket, socket, () -> true, () -> fail("member asked")));
  }

  @Test
  void onlyManagersCanSeeAndRevokeMembership() {
    member();
    String used = code;
    assertEquals("invite.already-member", run(issuer, "create ALEX"));
    assertEquals("Alex", arguments.get("player"));
    assertEquals("invite.list-empty", run(issuer, "list"));
    assertEquals("invite.list-member", run(manager, "list"));
    assertFalse(commands.execute(issuer, this, "revoke", "Alex"));
    assertFalse(commands.execute(issuer, this, "recover", "Alex", "Alice"));
    assertTrue(commands.complete(issuer, "revoke", "").isEmpty());
    assertEquals(List.of("Alex"), commands.complete(manager, "recover", "A"));
    assertEquals("invite.revoked", run(manager, "revoke aLeX"));
    assertEquals("Alex", arguments.get("player"));
    assertEquals(alex, saved.audit().getLast().player());
    assertTrue(whitelist.isEmpty());
    assertEquals(List.of(alex), kicked);
    assertEquals("invite.required", configure(socket, used));
    create();
    assertEquals("invite.code-invalid", configure(socket, used));
  }

  final Person alice = Person.offline("Alice");

  void recover() {
    assertEquals("invite.recovery-issued", run(manager, "recover ALEX Alice"));
    assertEquals("Alex", arguments.get("player"));
    assertEquals("Alice", arguments.get("new"));
    assertNull(
        sessions.configure(
            alice.id(), socket, socket, () -> true, () -> sessions.answer(socket, code)));
  }

  @Test
  void renamePreservesInviterAndDateOnlyAfterLogin() {
    member();
    long start = now;
    now += 5000;
    recover();
    run(manager, "cancel Alice");
    assertTrue(saved.members().containsKey(alex.id()));
    recover();
    now += Duration.ofDays(7).toMillis();
    assertEquals("invite.expired", login(alice, socket, true));
    assertTrue(saved.members().containsKey(alex.id()));
    recover();
    assertEquals("invite.accepted", login(alice, socket, true));
    assertEquals(Set.of(alice.id()), saved.members().keySet());
    assertTrue(whitelist.isEmpty());
    assertEquals(List.of(alex), kicked);
    assertEquals(new Membership(alice, issuer.actor(), start), saved.members().get(alice.id()));
    assertEquals("recovered", saved.audit().getLast().action());
    assertEquals(alex, saved.audit().getLast().other());
  }

  @Test
  void revokingSourceInvalidatesAnOutstandingProof() {
    member();
    recover();
    registered(alice, socket);
    run(manager, "revoke Alex");
    assertEquals("invite.required", login(alice, socket, true));
    assertEquals(List.of("invite.required", "unregister Alice"), events);
    assertTrue(whitelist.isEmpty());
    assertTrue(saved.invitations().isEmpty());
  }

  @Test
  void failuresDoNotPublishChanges() {
    String secret = create();
    fail = true;
    assertEquals("common.unexpected-error", run(console, "cancel Alex"));
    assertNull(configure(socket, secret));
    registered(alex, socket);
    assertEquals("invite.unavailable", login());
    assertEquals(List.of("invite.unavailable", "unregister Alex"), events);
    assertTrue(whitelist.isEmpty());
    assertEquals(1, saved.audit().size());
    fail = false;
    assertNull(configure(socket, secret));
    assertEquals("invite.accepted", login());
    fail = true;
    assertEquals("common.unexpected-error", run(console, "revoke Alex"));
    assertTrue(saved.members().containsKey(alex.id()));
    assertTrue(kicked.isEmpty());
    assertNull(login());
  }

  @Test
  void startupAuditsEveryEntryBeforeEmptyingTheWhitelist() throws Exception {
    member();
    var entries = Set.of(alex, alice, issuer.actor());
    whitelist.addAll(entries);
    fail = true;
    assertThrows(IOException.class, () -> service.clearWhitelist(entries));
    assertEquals(entries, whitelist);
    fail = false;
    service.clearWhitelist(entries);
    assertTrue(whitelist.isEmpty());
    assertNull(service.refusal(alex.id()));
    assertEquals(
        entries,
        saved.audit().stream()
            .filter(a -> a.action().equals("whitelist-removed"))
            .map(Audit::player)
            .collect(java.util.stream.Collectors.toSet()));
  }

  @Test
  void restartKeepsOnlyDigestAndHistory(@TempDir Path dir) throws Exception {
    var file = new RecordFile(dir.resolve("admission.json"));
    assertEquals(Records.empty(), file.load());
    String secret = create();
    file.save(saved);
    assertEquals(saved, file.load());
    if (Files.getFileAttributeView(dir, PosixFileAttributeView.class) != null)
      assertEquals(
          "rw-------",
          PosixFilePermissions.toString(
              Files.getPosixFilePermissions(dir.resolve("admission.json"))));
    var contents = Files.readString(dir.resolve("admission.json"));
    assertFalse(contents.contains(secret));
    assertFalse(contents.contains(secret.replace("-", "")));
    assertFalse(saved.toString().contains(secret));
    assertEquals("issued", file.load().audit().getFirst().action());
    memberAfterRestart(file);
  }

  void memberAfterRestart(RecordFile file) throws Exception {
    service = new Admission(file.load(), file, this, () -> now);
    sessions = new Sessions(service);
    assertNull(configure(socket, code));
    assertEquals("invite.accepted", login());
    assertEquals(alex, file.load().members().get(alex.id()).player());
  }

  static <T> T stub(Class<T> type, Function<String, Object> calls) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) -> calls.apply(method.getName())));
  }

  final AtomicBoolean writable = new AtomicBoolean();
  final Set<UUID> listed = new HashSet<>(Set.of(alex.id()));

  Server server(PluginManager manager) {
    var file = listed;
    var memory = new HashSet<>(file);
    var loader = Server.class.getClassLoader();
    var entry =
        Proxy.newProxyInstance(
            loader,
            new Class<?>[] {OfflinePlayer.class},
            (proxy, method, args) -> {
              if (method.getName().equals("getUniqueId")) return alex.id();
              if (method.getName().equals("getName")) return alex.name();
              if (method.getName().equals("isWhitelisted")) return memory.contains(alex.id());
              assertEquals("setWhitelisted", method.getName());
              memory.remove(alex.id());
              if (writable.get()) file.remove(alex.id());
              return null;
            });
    return stub(
        Server.class,
        method -> {
          if (method.equals("getOfflinePlayer")) return entry;
          if (method.equals("getPluginManager")) return manager;
          if (method.equals("getWhitelistedPlayers"))
            return memory.isEmpty() ? Set.of() : Set.of(entry);
          assertEquals("reloadWhitelist", method);
          memory.clear();
          memory.addAll(file);
          return null;
        });
  }

  @Test
  void aFailedStartRefusesEveryoneAndEmptiesTheWhitelist() {
    var registered = new ArrayList<Object>();
    var manager =
        (PluginManager)
            Proxy.newProxyInstance(
                PluginManager.class.getClassLoader(),
                new Class<?>[] {PluginManager.class},
                (proxy, method, args) -> {
                  assertEquals("registerEvents", method.getName());
                  registered.add(args[0]);
                  return null;
                });
    var log = new ArrayList<String>();
    var logger = Logger.getAnonymousLogger();
    logger.setFilter(entry -> !log.add(entry.getMessage()));
    var server = server(manager);
    var plugin =
        stub(Plugin.class, method -> method.equals("getServer") ? (Object) server : logger);
    MinecraftAdmissionPlugin.refuseEveryone(plugin, null);
    assertInstanceOf(Refusal.class, registered.getFirst());
    assertEquals(Set.of(alex.id()), listed);
    assertEquals("Could not empty the whitelist: Could not remove Alex", log.getLast());

    writable.set(true);
    MinecraftAdmissionPlugin.refuseEveryone(plugin, null);
    assertInstanceOf(Refusal.class, registered.getLast());
    assertTrue(listed.isEmpty());
    assertEquals("Removing Alex (" + alex.id() + ") from the whitelist.", log.getLast());
  }

  @Test
  void anUnsavedWhitelistRemovalFailsTheStart() {
    var players = new Whitelist(server(null), null);
    assertThrows(IllegalStateException.class, () -> players.removeFromWhitelist(alex));
    writable.set(true);
    assertDoesNotThrow(() -> players.removeFromWhitelist(alex));
    assertTrue(listed.isEmpty());
  }

  ProfileWhitelistVerifyEvent verification(Person person, boolean listed, boolean op) {
    var profile =
        stub(PlayerProfile.class, method -> method.equals("getName") ? person.name() : person.id());
    return new ProfileWhitelistVerifyEvent(profile, true, listed, op, null);
  }

  @Test
  void whitelistAndConfigurationRefusalsShowTheNameUsedToJoin() {
    create();
    var listener =
        new AdmissionListener(
            service, new Accounts(true, Set.of()), new Messages(MessageCatalogReader.bundled()));
    var event = verification(Person.offline("aLex"), false, false);
    listener.verify(event);
    assertFalse(event.isWhitelisted());
    assertEquals(
        """
        Server
        This server is invite-only, and aLex has no invitation.
        If you were already invited, join with the exact name on the invitation, capitals included.
        If not, ask someone on the server to invite you.\
        """,
        PlainTextComponentSerializer.plainText().serialize(event.kickMessage()));

    var kicks = new ArrayList<Component>();
    var connection =
        (PlayerConfigurationConnection)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {PlayerConfigurationConnection.class},
                (proxy, method, args) ->
                    switch (method.getName()) {
                      case "getProfile" -> event.getPlayerProfile();
                      case "getClientOption" -> "en_GB";
                      case "getAddress" -> socket;
                      case "isConnected" -> true;
                      case "disconnect" -> {
                        kicks.add((Component) args[0]);
                        yield null;
                      }
                      default -> throw new AssertionError(method);
                    });
    listener.configure(new AsyncPlayerConnectionConfigureEvent(connection));
    assertEquals(List.of(event.kickMessage()), kicks);
  }

  @Test
  void failedStartRefusesEvenMembersWhitelistedPlayersAndOperators(@TempDir Path dir)
      throws Exception {
    member();
    var catalog = Files.readString(Path.of("src/main/resources/messages.json"));
    var configured =
        new Messages(
            MessageCatalogReader.read(
                Files.writeString(
                    dir.resolve("messages.json"),
                    catalog.replace("Admission is unavailable.", "Closed."))));
    var returning = verification(alex, false, false);
    new AdmissionListener(service, new Accounts(true, Set.of()), configured).verify(returning);
    assertTrue(returning.isWhitelisted());

    var path = Files.writeString(dir.resolve("admission.json"), "{");
    assertThrows(IOException.class, new RecordFile(path)::load);
    var refusal = new Refusal(configured);
    for (var event :
        List.of(
            returning,
            verification(alice, true, false),
            verification(manager.actor(), true, true))) {
      refusal.verify(event);
      assertFalse(event.isWhitelisted());
      assertTrue(event.kickMessage().toString().contains("Closed."));
    }
    assertEquals("{", Files.readString(path));

    new Refusal(null).verify(returning);
    assertTrue(
        returning.kickMessage().toString().contains("Admission is unavailable. Try again later."));
  }

  record Accounts(boolean enabled, Set<Player> signedIn) implements AdmissionListener.Accounts {
    public boolean authenticated(Player player) {
      return signedIn.contains(player);
    }

    public void unregister(Player player) {
      fail();
    }
  }

  Player online(String name) {
    return (Player)
        Proxy.newProxyInstance(
            Player.class.getClassLoader(),
            new Class<?>[] {Player.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "isOnline" -> true;
                  case "locale" -> Locale.ENGLISH;
                  case "kick" -> {
                    events.add(name + " " + args[0]);
                    yield null;
                  }
                  case "equals" -> proxy == args[0];
                  case "hashCode" -> name.hashCode();
                  default -> throw new AssertionError(method);
                });
  }

  @Test
  void nobodyGetsInOnceAuthMeStops() {
    member();
    events.clear();
    var texts = new Messages(MessageCatalogReader.bundled());
    var signedIn = online("SignedIn");
    var waiting = online("Waiting");
    var running = new AdmissionListener(service, new Accounts(true, Set.of(signedIn)), texts);
    var returning = verification(alex, false, false);
    running.verify(returning);
    assertTrue(returning.isWhitelisted());
    running.join(new PlayerJoinEvent(waiting, Component.empty()));
    assertTrue(events.isEmpty());
    running.kickUnauthenticated(stub(Server.class, method -> List.of(signedIn, waiting)));
    assertEquals(1, events.size());
    assertTrue(events.getFirst().startsWith("Waiting "));
    assertTrue(events.getFirst().contains("Admission is unavailable. Try again later."));

    var stopped = new AdmissionListener(service, new Accounts(false, Set.of()), texts);
    stopped.verify(returning);
    assertFalse(returning.isWhitelisted());
    assertTrue(
        returning.kickMessage().toString().contains("Admission is unavailable. Try again later."));
    stopped.join(new PlayerJoinEvent(waiting, Component.empty()));
    assertEquals(2, events.size());
  }

  @Test
  void invalidFileStaysUntouched(@TempDir Path dir) throws Exception {
    var path = dir.resolve("admission.json");
    var file = new RecordFile(path);
    for (String bad :
        List.of(
            "",
            "{",
            "null",
            "{}",
            "{\"schemaVersion\":2,\"members\":{},\"invitations\":{},\"audit\":[]}",
            "{} {}")) {
      Files.writeString(path, bad);
      assertThrows(IOException.class, file::load);
      assertEquals(bad, Files.readString(path));
    }
  }

  @Test
  void simultaneousDialogsOnOneIpUseTheirOwnReplies() throws Exception {
    var other = new InetSocketAddress("127.0.0.1", 10002);
    var secret = create();
    var shown = new CountDownLatch(2);
    sessions = new Sessions(service, Duration.ofSeconds(5));
    try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
      var first =
          workers.submit(
              () -> sessions.configure(alex.id(), socket, socket, () -> true, shown::countDown));
      var second =
          workers.submit(
              () -> sessions.configure(alex.id(), other, other, () -> true, shown::countDown));
      assertTrue(shown.await(3, TimeUnit.SECONDS));
      sessions.answer(other, "wrong");
      sessions.answer(socket, secret);
      assertEquals("invite.code-invalid", second.get());
      assertNull(first.get());
      assertEquals("invite.required", login(alex, other, true));
      assertEquals("invite.accepted", login());
    }
  }

  @Test
  void issuingAndRedeemingDoNotLogTheSecret() {
    var output = new ByteArrayOutputStream();
    var handler = new StreamHandler(output, new SimpleFormatter());
    var root = Logger.getLogger("");
    root.addHandler(handler);
    try {
      member();
    } finally {
      root.removeHandler(handler);
      handler.close();
    }
    assertFalse(output.toString().contains(code));
    assertFalse(output.toString().contains(code.replace("-", "")));
  }
}
