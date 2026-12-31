import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import Ajv2020 from "ajv/dist/2020.js";
import addFormats from "ajv-formats";

import { fingerprintManifest } from "../src/canonicalization.mjs";
import {
  createProfileIndexValidator,
  createProtocolValidator,
} from "../src/reference-validator.mjs";

const root = new URL("../fixtures/approved-profiles/", import.meta.url);
async function read(path) {
  return JSON.parse(await readFile(new URL(path, root), "utf8"));
}
const schema = (name) => read(`../../schema/v1/${name}.schema.json`);
const validateManifest = createProtocolValidator(await schema("manifest"));
const validateIndex = createProfileIndexValidator(
  await schema("profile-index"),
  validateManifest,
);
const catalog = await read("catalog.json");
const manifests = new Map();
const fingerprints = new Map();
const documents = new Map();
const origin = `https://${(await read(catalog.manifests[0].path)).server.address}`;
const base = `${origin}/.well-known/minecraft-setup-manager/manifests/`;

assert.equal(catalog.algorithm, "msm-v1-sha256");
for (const fixture of catalog.manifests) {
  const { path } = fixture;
  const manifest = await read(path);
  assert.deepEqual(validateManifest(manifest).errors, [], path);
  assert.equal(`https://${manifest.server.address}`, origin, path);
  assert.equal(manifest.manifestVersion, fixture.manifestVersion, path);
  assert.deepEqual(
    manifest.profiles.map((p) => p.id),
    fixture.profiles,
    path,
  );
  const fingerprint = fingerprintManifest(manifest);
  assert.equal(fingerprint, fixture.fingerprint, path);
  manifests.set(path, manifest);
  fingerprints.set(path, fingerprint);
  documents.set(base + path, manifest);
}
assert.equal(manifests.size, 7);

const approvals = new Map();
for (const { id, approved } of catalog.generations) {
  const index = await read(`${id}.json`);
  assert.deepEqual(validateIndex(index, origin, documents).errors, [], id);
  assert.deepEqual(
    index.profiles,
    ["baseline", "visual"].map((profileId) => ({
      profileId,
      manifestUrl: base + approved[profileId],
      manifestFingerprint: fingerprints.get(approved[profileId]),
    })),
    id,
  );
  const [baseline, visual] = index.profiles.map((entry) =>
    documents.get(entry.manifestUrl),
  );
  assert.deepEqual(visual.resources.slice(0, 6), baseline.resources, id);
  approvals.set(
    id,
    new Map(
      index.profiles.map((entry) => [
        entry.profileId,
        entry.manifestFingerprint,
      ]),
    ),
  );
}

function generation(id) {
  assert.ok(approvals.has(id), id);
  return approvals.get(id);
}

function approved(set, { profileId, manifestFingerprint }) {
  return set.has(profileId) && set.get(profileId) === manifestFingerprint;
}

for (const { generation: id, record, accepted } of catalog.cases) {
  assert.ok(fingerprints.has(record.manifest));
  assert.equal(
    approved(generation(id), {
      profileId: record.profile,
      manifestFingerprint: fingerprints.get(record.manifest),
    }),
    accepted,
    JSON.stringify(record),
  );
}

const { before, after, profile } = catalog.sharedCounterexample;
function selected(path, profileId) {
  const manifest = manifests.get(path);
  assert.ok(manifest.profiles.some((p) => p.id === profileId));
  return manifest.resources.filter(
    (resource) =>
      !resource.profiles.length || resource.profiles.includes(profileId),
  );
}
assert.deepEqual(selected(before, profile), selected(after, profile));
assert.notDeepEqual(selected(before, "visual"), selected(after, "visual"));
assert.notEqual(fingerprints.get(before), fingerprints.get(after));

// Simulate observed file digests, independently of how files were installed.
const files = await read("files.json");
const deployment = catalog.generations.find((g) => g.id === files.generation);
for (const example of files.cases) {
  const { profileId, extraFrom } = example;
  const expected = selected(deployment.approved[profileId], profileId);
  const observed = new Map();
  const installed = extraFrom
    ? selected(deployment.approved[extraFrom], extraFrom)
    : expected;
  for (const { id, target, fileName, hashes } of installed) {
    if (id === example.missing) continue;
    const directory = id === example.wrongTarget ? "config" : target;
    const name = id === example.wrongName ? `${fileName}.old` : fileName;
    observed.set(
      `${directory}/${name}`,
      id === example.wrongSha512 ? "0".repeat(128) : hashes.sha512,
    );
  }
  assert.equal(
    expected.every(
      ({ target, fileName, hashes }) =>
        observed.get(`${target}/${fileName}`) === hashes.sha512,
    ),
    example.accepted,
    JSON.stringify(example),
  );
}

const ajv = new Ajv2020({ strict: true });
addFormats(ajv);
const requestValid = ajv.compile(await schema("attestation-request"));
const responseValid = ajv.compile(await schema("attestation-response"));
const problemValid = ajv.compile(await schema("problem"));
const vectors = await read("redemptions.json");
const interleavings = await read("interleavings.json");
const { challenge } = vectors;
assert.equal(challenge.issuedAfter, "authentication");
assert.equal(challenge.expiresInSeconds, 600);
assert.equal(vectors.cases.length, 6);
assert.deepEqual(challenge.approvedFingerprints, [
  ...generation("g3").values(),
]);

// One test challenge, no game connection or client-supplied identity.
function issue(id) {
  return {
    player: challenge.issuedTo,
    code: challenge.code,
    issued: new Map(generation(id)),
    expires: challenge.expiresInSeconds,
  };
}

function normalize(code) {
  return code.replaceAll("-", "").toUpperCase();
}

function redeem(state, request, elapsed, storageUnavailable) {
  const pending = state.pending;
  if (!pending || normalize(request.challenge) !== normalize(pending.code)) {
    return { status: 404, code: "challenge_invalid" };
  }
  if (elapsed >= pending.expires)
    return { status: 410, code: "challenge_expired" };
  const { manifestFingerprint, profileId } = request;
  for (const set of [pending.issued, state.current]) {
    if (![...set.values()].includes(manifestFingerprint))
      return { status: 409, code: "fingerprint_mismatch" };
    if (!approved(set, request))
      return { status: 409, code: "profile_invalid" };
  }
  if (storageUnavailable)
    return { status: 503, code: "attestation_unavailable" };
  state.record = { player: pending.player, manifestFingerprint, profileId };
  state.pending = null;
  return { status: 200 };
}

function runCase(vector, priorRecord) {
  const { id, request, issue: issued = "g3" } = vector;
  assert.ok(requestValid(request), id);
  const state = {
    pending: issue(issued),
    current: generation(issued),
    record: priorRecord,
  };
  if (vector.after) {
    const first = vectors.cases.find((c) => c.id === vector.after);
    assert.deepEqual(
      redeem(state, first.request, 0, false),
      { status: 200 },
      id,
    );
    assert.deepEqual(state.record, first.record, id);
  }
  const saved = structuredClone(state.record);
  if (vector.restart) state.pending = null;
  if (vector.publishBeforeCommit)
    state.current = generation(vector.publishBeforeCommit);
  const result = redeem(
    state,
    request,
    vector.elapsedSeconds ?? 0,
    vector.storageUnavailable,
  );
  assert.equal(result.status, vector.status, id);
  if (result.status !== 200) {
    assert.equal(result.code, vector.code, id);
    assert.ok(problemValid({ type: "about:blank", title: id, ...result }), id);
    assert.deepEqual(state.record, saved, id);
    return;
  }
  assert.ok(
    responseValid({
      status: "accepted",
      manifestFingerprint: state.record.manifestFingerprint,
    }),
    id,
  );
  assert.deepEqual(
    state.record,
    vector.record ?? {
      player: challenge.issuedTo,
      profileId: request.profileId,
      manifestFingerprint: request.manifestFingerprint,
    },
    id,
  );
  assert.equal(state.pending, null, id);
  if (vector.publishAfterCommit)
    state.current = generation(vector.publishAfterCommit);
  assert.equal(
    approved(state.current, state.record),
    vector.compliant ?? true,
    id,
  );
}

// An invitation has no approval snapshot and stays pending after redemption.
const invitations = await read("invitations.json");
const { invitation } = invitations;
assert.equal(normalize(invitation.code).length, 20);

function redeemInvitation(state, request, vector) {
  if (vector.state === "unavailable")
    return { status: 503, code: "attestation_unavailable" };
  if (
    ["cancelled", "consumed"].includes(vector.state) ||
    normalize(request.challenge) !== normalize(invitation.code)
  )
    return { status: 404, code: "challenge_invalid" };
  const pending = {
    player: invitation.invited,
    code: invitation.code,
    issued: state.current,
    expires: invitation.expiresInSeconds,
  };
  return redeem(
    Object.assign(state, { pending }),
    request,
    vector.elapsedSeconds ?? 0,
    vector.storageUnavailable,
  );
}

for (const vector of invitations.cases) {
  const { id, request } = vector;
  assert.ok(requestValid(request), id);
  const state = {
    current: generation(vector.publishBeforeCommit ?? vector.issue ?? "g3"),
    record: null,
  };
  if (vector.after) {
    const first = invitations.cases.find((c) => c.id === vector.after);
    assert.equal(redeemInvitation(state, first.request, first).status, 200, id);
  }
  const saved = state.record;
  const result = redeemInvitation(state, request, vector);
  assert.equal(result.status, vector.status, id);
  assert.equal(result.code, vector.code, id);
  const { manifestFingerprint, profileId } = request;
  assert.deepEqual(
    state.record,
    result.status === 200
      ? { player: invitation.invited, manifestFingerprint, profileId }
      : saved,
    id,
  );
}
assert.equal(new Set(invitations.cases.map((c) => c.id)).size, 15);

const cases = [...vectors.cases, ...interleavings.cases];
assert.equal(new Set(cases.map((c) => c.id)).size, 21);
for (const vector of cases) {
  runCase(vector, null);
  if (vector.status !== 200) runCase(vector, vectors.cases[0].record);
}

for (const profileId of ["baseline", "visual"]) {
  const success = (route) =>
    cases.find((c) => c.id === `${route}-${profileId}`);
  const manual = success("manual");
  const managed = success("automated");
  assert.equal(manual.route, "manual");
  assert.equal(managed.route, "automated");
  assert.deepEqual(manual.request, managed.request);
  assert.equal(requestValid({ ...manual.request, route: manual.route }), false);
  assert.equal(
    requestValid({ ...manual.request, player: challenge.issuedTo }),
    false,
  );
}

console.log(
  `Validated ${manifests.size} manifests, ${approvals.size} indexes, ${files.cases.length} file checks, ${catalog.cases.length} compliance and ${cases.length} redemption and ${invitations.cases.length} invitation cases.`,
);
