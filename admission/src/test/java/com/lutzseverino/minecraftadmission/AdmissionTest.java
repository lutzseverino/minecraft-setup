package com.lutzseverino.minecraftadmission;

import static org.junit.jupiter.api.Assertions.*;

import com.lutzseverino.minecraftadmission.application.*;
import com.lutzseverino.minecraftadmission.domain.*;
import com.lutzseverino.minecraftadmission.domain.Records.*;
import com.lutzseverino.minecraftadmission.infrastructure.RecordFile;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AdmissionTest implements Admission.Mirror, Commands.Reply {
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

  public void add(Person p) {
    whitelist.add(p);
  }

  public void remove(Person p) {
    whitelist.remove(p);
  }

  public void kick(Person p) {
    kicked.add(p);
  }

  public void send(String key, Map<String, Object> args) {
    messages.add(key);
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

  String login() {
    return sessions.login(alex.id(), socket, true);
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
    assertEquals("invite.required", sessions.login(alex.id(), socket, false));
    assertNull(configure(socket, secret));
    assertEquals("invite.accepted", login());
    assertTrue(saved.invitations().isEmpty());
    assertEquals(Set.of(alex), whitelist);
    assertNull(login());
  }

  final Commands.Access issuer = new Commands.Access(Person.offline("Ivy"), true, true, false);
  final Commands.Access manager = new Commands.Access(Person.offline("Max"), true, false, true);

  @Test
  void expiresAtSevenDaysAndOldProofCannotConsumeAReplacement() {
    String first = create();
    assertNull(configure(socket, first));
    now += Duration.ofDays(7).toMillis();
    assertEquals("invite.expired", login());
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
    assertEquals("invite.required", sessions.login(alex.id(), other, true));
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
    assertEquals("invite.not-found", run(issuer, "cancel Alex"));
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
    assertEquals("invite.list-empty", run(issuer, "list"));
    assertEquals("invite.list-member", run(manager, "list"));
    assertFalse(commands.execute(issuer, this, "revoke", "Alex"));
    assertFalse(commands.execute(issuer, this, "recover", "Alex", "Alice"));
    assertTrue(commands.complete(issuer, "revoke", "").isEmpty());
    assertEquals(List.of("Alex"), commands.complete(manager, "recover", "A"));
    assertEquals("invite.revoked", run(manager, "revoke Alex"));
    assertTrue(whitelist.isEmpty());
    assertEquals(List.of(alex), kicked);
    assertEquals("invite.required", configure(socket, used));
    create();
    assertEquals("invite.code-invalid", configure(socket, used));
  }

  final Person alice = Person.offline("Alice");

  void recover() {
    assertEquals("invite.recovery-issued", run(manager, "recover Alex Alice"));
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
    assertEquals(Set.of(alex), whitelist);
    recover();
    now += Duration.ofDays(7).toMillis();
    assertEquals("invite.expired", sessions.login(alice.id(), socket, true));
    assertEquals(Set.of(alex), whitelist);
    recover();
    assertEquals("invite.accepted", sessions.login(alice.id(), socket, true));
    assertEquals(Set.of(alice), whitelist);
    assertEquals(List.of(alex), kicked);
    assertEquals(new Membership(alice, issuer.actor(), start), saved.members().get(alice.id()));
    assertEquals("recovered", saved.audit().getLast().action());
    assertEquals(alex, saved.audit().getLast().other());
  }

  @Test
  void revokingSourceInvalidatesAnOutstandingProof() {
    member();
    recover();
    run(manager, "revoke Alex");
    assertEquals("invite.required", sessions.login(alice.id(), socket, true));
    assertTrue(whitelist.isEmpty());
    assertTrue(saved.invitations().isEmpty());
  }

  @Test
  void failuresDoNotPublishChanges() {
    String secret = create();
    fail = true;
    assertEquals("common.unexpected-error", run(console, "cancel Alex"));
    assertNull(configure(socket, secret));
    assertEquals("invite.unavailable", login());
    assertTrue(whitelist.isEmpty());
    assertEquals(1, saved.audit().size());
    fail = false;
    assertNull(configure(socket, secret));
    assertEquals("invite.accepted", login());
    fail = true;
    assertEquals("common.unexpected-error", run(console, "revoke Alex"));
    assertEquals(Set.of(alex), whitelist);
    assertTrue(kicked.isEmpty());
    assertNull(login());
  }

  @Test
  void mirrorRepairsAreAudited() throws Exception {
    member();
    whitelist.clear();
    whitelist.add(alice);
    whitelist.add(issuer.actor());
    service.reconcile(whitelist);
    assertEquals(Set.of(alex), whitelist);
    assertEquals(
        Set.of(alice, issuer.actor()),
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
      assertEquals("invite.required", sessions.login(alex.id(), other, true));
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
