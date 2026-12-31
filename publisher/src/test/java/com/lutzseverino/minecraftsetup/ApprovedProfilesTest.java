package com.lutzseverino.minecraftsetup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lutzseverino.minecraftsetup.application.AttestationError;
import com.lutzseverino.minecraftsetup.application.AttestationRequest;
import com.lutzseverino.minecraftsetup.application.AttestationService;
import com.lutzseverino.minecraftsetup.application.ChallengeIssuer;
import com.lutzseverino.minecraftsetup.application.ComplianceRepository;
import com.lutzseverino.minecraftsetup.application.InvitationLookup;
import com.lutzseverino.minecraftsetup.application.LoginGateService;
import com.lutzseverino.minecraftsetup.application.ManifestPublicationService;
import com.lutzseverino.minecraftsetup.application.ManifestUnavailableException;
import com.lutzseverino.minecraftsetup.application.PublicationException;
import com.lutzseverino.minecraftsetup.application.RepositoryException;
import com.lutzseverino.minecraftsetup.domain.ChallengeCode;
import com.lutzseverino.minecraftsetup.domain.ComplianceRecord;
import com.lutzseverino.minecraftsetup.domain.FailurePolicy;
import com.lutzseverino.minecraftsetup.domain.GateMode;
import com.lutzseverino.minecraftsetup.domain.GateOutcome;
import com.lutzseverino.minecraftsetup.domain.ManifestFingerprint;
import com.lutzseverino.minecraftsetup.domain.ManifestGeneration;
import com.lutzseverino.minecraftsetup.domain.ProfileId;
import com.lutzseverino.minecraftsetup.domain.SetupChallenge;
import com.lutzseverino.minecraftsetup.domain.SetupCompliancePolicy;
import com.lutzseverino.minecraftsetup.infrastructure.http.LoopbackSetupHttpServer;
import com.lutzseverino.minecraftsetup.infrastructure.manifest.CachedManifestSnapshotProvider;
import com.lutzseverino.minecraftsetup.infrastructure.manifest.ProfileIndexReader;
import com.lutzseverino.minecraftsetup.infrastructure.manifest.ProtocolManifestReader;
import com.lutzseverino.minecraftsetup.infrastructure.persistence.InMemoryChallengeRepository;
import com.lutzseverino.minecraftsetup.infrastructure.persistence.JsonComplianceRepository;
import com.lutzseverino.minecraftsetup.infrastructure.publisher.AtomicFileManifestPublisher;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ApprovedProfilesTest {
  private static final Path ROOT = Path.of("../protocol/fixtures/approved-profiles");
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final SetupCompliancePolicy POLICY =
      new SetupCompliancePolicy(GateMode.ENFORCE, FailurePolicy.ALLOW);
  private final Map<String, ManifestGeneration> generations = new HashMap<>();

  private static JsonNode fixture(String name) throws Exception {
    return JSON.readTree(ROOT.resolve(name + ".json").toFile());
  }

  @BeforeEach
  void loadGenerations() throws Exception {
    for (JsonNode generation : fixture("catalog").get("generations")) {
      String id = generation.get("id").asText();
      List<Path> paths = new ArrayList<>();
      generation.get("approved").forEach(file -> paths.add(ROOT.resolve(file.asText())));
      String origin =
          URI.create(fixture(id).at("/profiles/0/manifestUrl").asText()).resolve("/").toString();
      generations.put(id, new ProfileIndexReader(origin, paths).load());
    }
  }

  @Test
  void catalogComplianceUsesExactPairs() throws Exception {
    var catalog = fixture("catalog");
    Map<String, ManifestFingerprint> fingerprints = new HashMap<>();
    for (JsonNode spec : catalog.get("manifests")) {
      String path = spec.get("path").asText();
      var manifest = new ProtocolManifestReader(ROOT.resolve(path)).read();
      assertEquals(spec.get("fingerprint").asText(), manifest.fingerprint().value());
      fingerprints.put(path, manifest.fingerprint());
      var single = new ManifestGeneration(manifest);
      for (JsonNode profile : spec.get("profiles")) {
        assertTrue(
            single.approvals().contains(new ProfileId(profile.asText()), manifest.fingerprint()));
      }
      assertFalse(single.approvals().contains(new ProfileId("unknown"), manifest.fingerprint()));
    }
    for (JsonNode test : catalog.get("cases")) {
      var record =
          new ComplianceRecord(
              UUID.randomUUID(),
              fingerprints.get(test.at("/record/manifest").asText()),
              new ProfileId(test.at("/record/profile").asText()),
              Instant.EPOCH);
      var outcome =
          POLICY.decide(
              false,
              Optional.of(record),
              generations.get(test.get("generation").asText()).approvals());
      assertEquals(
          test.get("accepted").asBoolean(), outcome == GateOutcome.ALLOW_CURRENT, test.toString());
    }
  }

  @Test
  void publishesEachIndexAndRevalidatesItsCanonicalDocuments(@TempDir Path dir) throws Exception {
    var publisher = new AtomicFileManifestPublisher(dir.resolve("manifest.json"));
    for (String id : List.of("g1", "g2", "g3")) {
      publisher.publish(generations.get(id));
      JsonNode expected = fixture(id);
      for (JsonNode entry : expected.get("profiles")) {
        String fingerprint = entry.get("manifestFingerprint").asText();
        String file = fingerprint.split(":")[1] + ".json";
        String url = entry.get("manifestUrl").asText();
        ((ObjectNode) entry).put("manifestUrl", url.substring(0, url.lastIndexOf('/') + 1) + file);
        Path path = dir.resolve("manifests").resolve(file);
        assertEquals(fingerprint, new ProtocolManifestReader(path).read().fingerprint().value());
        assertEquals(
            file,
            HexFormat.of()
                    .formatHex(
                        MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)))
                + ".json");
      }
      assertEquals(expected, JSON.readTree(dir.resolve("profiles.json").toFile()));
      assertEquals(
          expected.at("/profiles/0/manifestFingerprint").asText(),
          new ProtocolManifestReader(dir.resolve("manifest.json")).read().fingerprint().value());
    }
  }

  @Test
  void rejectsBadSetsBeforeWriting(@TempDir Path dir) throws Exception {
    Path baseline = ROOT.resolve("baseline-2026.11.1.json");
    for (List<Path> sources :
        List.of(
            List.of(baseline, baseline),
            List.of(ROOT.resolve("shared-2026.11.1.json")),
            List.of(baseline, ROOT.resolve("catalog.json")),
            Collections.nCopies(17, baseline))) {
      var service =
          new ManifestPublicationService(
              new ProfileIndexReader("https://example.org", sources),
              new CachedManifestSnapshotProvider(),
              new AtomicFileManifestPublisher(dir.resolve("manifest.json")));
      assertThrows(ManifestUnavailableException.class, service::publish);
      assertFalse(Files.exists(dir.resolve("manifests")));
    }
    for (String invalid :
        List.of(
            "",
            "http://example.org",
            "https://example.org/path",
            "https://user@example.org",
            "https://127.0.0.1")) {
      assertThrows(
          ManifestUnavailableException.class,
          new ProfileIndexReader(invalid, List.of(baseline))::load);
    }
  }

  @Test
  void conflictsAndFailedIndexSwitchKeepPreviousPublication(@TempDir Path dir) throws Exception {
    Path output = dir.resolve("manifest.json");
    Path index = dir.resolve("profiles.json");
    var publisher = new AtomicFileManifestPublisher(output);
    var active = new CachedManifestSnapshotProvider();
    new ManifestPublicationService(() -> generations.get("g1"), active, publisher).publish();
    String legacy = Files.readString(output);
    String prior = Files.readString(index);
    Path conflict =
        dir.resolve(generations.get("g3").manifests().get(1).fingerprint().documentPath());
    Files.writeString(conflict, "existing");
    var change = new ManifestPublicationService(() -> generations.get("g3"), active, publisher);
    assertThrows(PublicationException.class, change::publish);
    assertEquals("existing", Files.readString(conflict));
    assertEquals(legacy, Files.readString(output));
    assertEquals(prior, Files.readString(index));
    assertSame(generations.get("g1"), active.current());
    Files.delete(conflict);
    Files.delete(index);
    Files.createDirectory(index);
    assertThrows(PublicationException.class, change::publish);
    assertEquals(legacy, Files.readString(output));
    assertSame(generations.get("g1"), active.current());
  }

  private final HttpClient client = HttpClient.newHttpClient();
  private static final Clock CLOCK = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);

  private static URI endpoint(LoopbackSetupHttpServer server) {
    return URI.create(
        "http://127.0.0.1:" + server.port() + LoopbackSetupHttpServer.ATTESTATION_PATH);
  }

  @Test
  void indexHasIndependentValidatorAndOldUrlsRemainReadable() throws Exception {
    var registry = new CachedManifestSnapshotProvider();
    registry.activate(generations.get("g1"));
    var service =
        new AttestationService(
            new InMemoryChallengeRepository(CLOCK, 10), new Records(), registry, CLOCK);
    try (var server =
        new LoopbackSetupHttpServer("127.0.0.1", 0, false, registry, service, CLOCK)) {
      server.start();
      URI index = endpoint(server).resolve("profiles.json");
      var first =
          client.send(HttpRequest.newBuilder(index).build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(generations.get("g1").index().orElseThrow(), first.body());
      String etag = first.headers().firstValue("ETag").orElseThrow();
      var revalidate = HttpRequest.newBuilder(index).header("If-None-Match", etag).build();
      assertEquals(
          304, client.send(revalidate, HttpResponse.BodyHandlers.discarding()).statusCode());
      registry.activate(generations.get("g2"));
      assertEquals(
          200, client.send(revalidate, HttpResponse.BodyHandlers.discarding()).statusCode());
      registry.activate(new ManifestGeneration(generations.get("g3").defaultManifest()));
      assertEquals(
          404, client.send(revalidate, HttpResponse.BodyHandlers.discarding()).statusCode());
      var old = generations.get("g1").manifests().get(1);
      URI url = index.resolve(old.fingerprint().documentPath());
      assertArrayEquals(
          old.publishedBytes(),
          client
              .send(HttpRequest.newBuilder(url).build(), HttpResponse.BodyHandlers.ofByteArray())
              .body());
      for (String invalid : List.of(url + "/suffix", index + "extra")) {
        assertEquals(
            404,
            client
                .send(
                    HttpRequest.newBuilder(URI.create(invalid)).build(),
                    HttpResponse.BodyHandlers.discarding())
                .statusCode());
      }
    }
  }

  private static class Records implements ComplianceRepository {
    final Map<UUID, ComplianceRecord> saved = new ConcurrentHashMap<>();
    boolean fail;

    public Optional<ComplianceRecord> find(UUID id) {
      return Optional.ofNullable(saved.get(id));
    }

    public void save(ComplianceRecord record) throws RepositoryException {
      if (fail) throw new RepositoryException("storage unavailable", new IOException());
      saved.put(record.playerId(), record);
    }
  }

  @Test
  void redeemAllCasesOverHttp() throws Exception {
    var redemptions = fixture("redemptions");
    Map<String, JsonNode> cases = new HashMap<>();
    for (JsonNode test : redemptions.get("cases")) {
      cases.put(test.get("id").asText(), test);
      exercise(test, redemptions.get("challenge"), cases.get(test.path("after").asText()));
    }
    for (JsonNode test : fixture("interleavings").get("cases")) {
      exercise(test, redemptions.get("challenge"), null);
    }
  }

  @Test
  void redeemInvitationCodesOverHttp() throws Exception {
    var fixture = fixture("invitations");
    Map<String, JsonNode> cases = new HashMap<>();
    for (JsonNode test : fixture.get("cases")) {
      cases.put(test.get("id").asText(), test);
      redeemInvitation(test, fixture.get("invitation"), cases.get(test.path("after").asText()));
    }
  }

  private void redeemInvitation(JsonNode test, JsonNode invitation, JsonNode previous)
      throws Exception {
    String id = test.get("id").asText();
    UUID player = UUID.fromString(invitation.get("invited").asText());
    var registry = new CachedManifestSnapshotProvider();
    registry.activate(generations.get(test.path("issue").asText("g3")));
    var records = new Records();
    records.fail = test.path("storageUnavailable").asBoolean();
    boolean expired =
        test.path("elapsedSeconds").asLong() >= invitation.get("expiresInSeconds").asLong();
    // Admission answers these cases. Its own tests cover how it decides.
    InvitationLookup invitations =
        code -> {
          var error =
              switch (test.path("state").asText()) {
                case "unavailable" -> AttestationError.ATTESTATION_UNAVAILABLE;
                case "cancelled", "consumed" -> AttestationError.CHALLENGE_INVALID;
                default ->
                    !code.equals(new ChallengeCode(invitation.get("code").asText()))
                        ? AttestationError.CHALLENGE_INVALID
                        : expired ? AttestationError.CHALLENGE_EXPIRED : null;
              };
          if (error != null) throw new InvitationLookup.RejectedException(error);
          return player;
        };
    var service =
        new AttestationService(
            new InMemoryChallengeRepository(CLOCK, 10), records, registry, CLOCK, invitations);
    try (var server =
        new LoopbackSetupHttpServer("127.0.0.1", 0, false, registry, service, CLOCK)) {
      server.start();
      if (previous != null)
        assertEquals(
            200,
            client
                .send(post(endpoint(server), previous), HttpResponse.BodyHandlers.discarding())
                .statusCode());
      if (test.has("publishBeforeCommit"))
        registry.activate(generations.get(test.get("publishBeforeCommit").asText()));
      var result = client.send(post(endpoint(server), test), HttpResponse.BodyHandlers.ofString());
      assertEquals(test.get("status").asInt(), result.statusCode(), id);
      if (result.statusCode() != 200) {
        assertEquals(test.get("code"), JSON.readTree(result.body()).get("code"), id);
        assertTrue(records.saved.isEmpty(), id);
        return;
      }
      var request = test.get("request");
      var record = records.find(player).orElseThrow();
      assertEquals(request.get("manifestFingerprint").asText(), record.fingerprint().value(), id);
      assertEquals(request.get("profileId").asText(), record.profileId().value(), id);
    }
  }

  private static HttpRequest post(URI uri, JsonNode test) {
    return HttpRequest.newBuilder(uri)
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(test.get("request").toString()))
        .build();
  }

  private void exercise(JsonNode test, JsonNode challenge, JsonNode previous) throws Exception {
    String id = test.get("id").asText();
    var registry = new CachedManifestSnapshotProvider();
    registry.activate(generations.get(test.path("issue").asText("g3")));
    var challenges = new InMemoryChallengeRepository(CLOCK, 100);
    var records = new Records();
    UUID player = UUID.fromString(challenge.get("issuedTo").asText());
    var issuer =
        new ChallengeIssuer(
            challenges,
            () -> new ChallengeCode(challenge.get("code").asText()),
            CLOCK,
            Duration.ofSeconds(challenge.get("expiresInSeconds").asLong()));
    var gate = new LoginGateService(POLICY, registry, records, issuer);
    assertEquals(
        challenge.get("code").asText(),
        gate.decide(player, false).challengeCode().orElseThrow().displayValue());
    if (test.path("restart").asBoolean()) challenges = new InMemoryChallengeRepository(CLOCK, 100);
    records.fail = test.path("storageUnavailable").asBoolean();
    Clock commit = Clock.offset(CLOCK, Duration.ofSeconds(test.path("elapsedSeconds").asLong()));
    var service = new AttestationService(challenges, records, registry, commit);
    try (var server =
        new LoopbackSetupHttpServer("127.0.0.1", 0, false, registry, service, commit)) {
      server.start();
      if (previous != null) {
        assertEquals(
            200,
            client
                .send(post(endpoint(server), previous), HttpResponse.BodyHandlers.discarding())
                .statusCode());
      }
      var before = Map.copyOf(records.saved);
      var request = post(endpoint(server), test);
      CompletableFuture<HttpResponse<String>> response;
      synchronized (registry) {
        response = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        if (test.has("publishBeforeCommit")) {
          registry.activate(generations.get(test.get("publishBeforeCommit").asText()));
        }
      }
      var result = response.get();
      assertEquals(test.get("status").asInt(), result.statusCode(), id);
      JsonNode body = JSON.readTree(result.body());
      if (result.statusCode() != 200) {
        assertEquals(test.get("code"), body.get("code"), id);
        assertEquals(before, records.saved, id);
        return;
      }
      var record = records.find(player).orElseThrow();
      var expected = test.has("record") ? test.get("record") : test.get("request");
      assertEquals(expected.path("player").asText(player.toString()), record.playerId().toString());
      assertEquals(expected.get("manifestFingerprint").asText(), record.fingerprint().value());
      assertEquals(expected.get("profileId").asText(), record.profileId().value());
      assertEquals(commit.instant(), record.validatedAt());
      assertEquals(expected.get("manifestFingerprint"), body.get("manifestFingerprint"));
      if (test.has("publishAfterCommit"))
        registry.activate(generations.get(test.get("publishAfterCommit").asText()));
      assertEquals(
          test.path("compliant").asBoolean(true),
          gate.decide(player, false).outcome() == GateOutcome.ALLOW_CURRENT,
          id);
    }
  }

  @Test
  void singlePublicationPreservesSourceBytesAndOnlyRetiresPublishedIndex(@TempDir Path dir)
      throws Exception {
    Path index = dir.resolve("profiles.json");
    Path manifest = dir.resolve("manifest.json");
    var publisher = new AtomicFileManifestPublisher(manifest);
    Path source = ROOT.resolve("shared-2026.11.1.json");
    var single = new ManifestGeneration(new ProtocolManifestReader(source).read());
    Files.writeString(index, "unrelated");
    publisher.publish(single);
    assertEquals("unrelated", Files.readString(index));
    Files.delete(index);
    publisher.publish(generations.get("g1"));
    publisher.publish(single);
    assertFalse(Files.exists(index));
    assertArrayEquals(Files.readAllBytes(source), Files.readAllBytes(manifest));
  }

  @Test
  void publicationWaitsForRedemptionToFinishSaving() throws Exception {
    var registry = new CachedManifestSnapshotProvider();
    registry.activate(generations.get("g1"));
    var challenges = new InMemoryChallengeRepository(CLOCK, 10);
    var code = new ChallengeCode("0123456789ABCDEF");
    challenges.saveReplacingPlayerChallenge(
        new SetupChallenge(
            UUID.randomUUID(),
            code,
            registry.current().approvals(),
            Instant.EPOCH.plusSeconds(600)));
    var saving = new CountDownLatch(1);
    var finishSave = new CountDownLatch(1);
    var records =
        new Records() {
          @Override
          public void save(ComplianceRecord record) throws RepositoryException {
            saving.countDown();
            try {
              assertTrue(finishSave.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException ex) {
              throw new AssertionError(ex);
            }
            super.save(record);
          }
        };
    var service = new AttestationService(challenges, records, registry, CLOCK);
    var requested = registry.current().defaultManifest();
    var request =
        new AttestationRequest(
            1, code, requested.fingerprint(), new ProfileId("baseline"), "test", "1");
    var ready = new CountDownLatch(1);
    var publish =
        new ManifestPublicationService(
            () -> {
              ready.countDown();
              return generations.get("g3");
            },
            registry,
            ignored -> {});
    var workers = Executors.newFixedThreadPool(2);
    try {
      var redemption = workers.submit(() -> service.redeem(request));
      assertTrue(saving.await(5, TimeUnit.SECONDS));
      var publication = workers.submit(publish::publish);
      assertTrue(ready.await(5, TimeUnit.SECONDS));
      assertThrows(TimeoutException.class, () -> publication.get(150, TimeUnit.MILLISECONDS));
      finishSave.countDown();
      assertEquals(
          requested.fingerprint(),
          redemption.get(5, TimeUnit.SECONDS).acceptedFingerprint().orElseThrow());
      assertSame(generations.get("g3"), publication.get(5, TimeUnit.SECONDS));
    } finally {
      finishSave.countDown();
      workers.shutdownNow();
    }
  }

  @Test
  void onlyUnchangedSetsForTheSamePlayerReuseACode() {
    var count = new AtomicInteger();
    var issuer =
        new ChallengeIssuer(
            new InMemoryChallengeRepository(CLOCK, 10),
            () -> new ChallengeCode("0123456789ABCDE" + count.incrementAndGet()),
            CLOCK,
            Duration.ofMinutes(10));
    UUID id = UUID.randomUUID();
    var initial = generations.get("g1").approvals();
    var first = issuer.issue(id, initial);
    assertNotEquals(first.code(), issuer.issue(UUID.randomUUID(), initial).code());
    assertEquals(first, issuer.issue(id, generations.get("g1").approvals()));
    assertNotEquals(first.code(), issuer.issue(id, generations.get("g2").approvals()).code());
  }

  @Test
  void existingRecordsFollowChangesToTheWholeSharedManifest(@TempDir Path dir) throws Exception {
    var shared = fixture("catalog").get("sharedCounterexample");
    var before =
        new ManifestGeneration(
            new ProtocolManifestReader(ROOT.resolve(shared.get("before").asText())).read());
    var after =
        new ManifestGeneration(
            new ProtocolManifestReader(ROOT.resolve(shared.get("after").asText())).read());
    UUID player = UUID.randomUUID();
    Path file = dir.resolve("compliance.json");
    Files.writeString(
        file,
        """
        {"%s":{"manifestFingerprint":"%s","profileId":"%s","validatedAt":"2026-07-10T00:00:00Z"}}
        """
            .formatted(
                player,
                before.defaultManifest().fingerprint().value(),
                shared.get("profile").asText()));
    var record = new JsonComplianceRepository(file).find(player);
    assertEquals(GateOutcome.ALLOW_CURRENT, POLICY.decide(false, record, before.approvals()));
    assertEquals(GateOutcome.DENY_SETUP_OUTDATED, POLICY.decide(false, record, after.approvals()));
  }
}
