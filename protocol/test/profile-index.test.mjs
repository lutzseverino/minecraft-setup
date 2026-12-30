import assert from "node:assert/strict";
import test from "node:test";

import manifest from "../fixtures/v1/valid/minimal-vanilla.json" with {
  type: "json",
};
import schema from "../schema/v1/manifest.schema.json" with { type: "json" };
import indexSchema from "../schema/v1/profile-index.schema.json" with {
  type: "json",
};
import { fingerprintManifest } from "../src/canonicalization.mjs";
import {
  createProfileIndexValidator,
  createProtocolValidator,
} from "../src/reference-validator.mjs";

const validate = createProfileIndexValidator(
  indexSchema,
  createProtocolValidator(schema),
);
const origin = "https://play.example.com";
const entry = {
  profileId: "default",
  manifestUrl: `${origin}/default-1.json`,
  manifestFingerprint: fingerprintManifest(manifest),
};
const index = { schemaVersion: 1, profiles: [entry] };
const documents = new Map([[entry.manifestUrl, manifest]]);

test("accepts a pinned v1 manifest only for its own profile", () => {
  assert.deepEqual(validate(index, origin, documents), {
    valid: true,
    errors: [],
  });
  for (const change of [
    { profileId: "Default" },
    { manifestFingerprint: `msm-v1-sha256:${"0".repeat(64)}` },
    { manifestUrl: `${origin}/missing.json` },
  ]) {
    assert.equal(
      validate(
        { ...index, profiles: [{ ...entry, ...change }] },
        origin,
        documents,
      ).valid,
      false,
    );
  }
  for (const bad of [
    { ...manifest, resources: null },
    { ...manifest, install: { ...manifest.install, gameDirectoryName: "NUL" } },
    {
      ...manifest,
      profiles: [
        ...manifest.profiles,
        { ...manifest.profiles[0], id: "second" },
      ],
    },
  ]) {
    const pinned = {
      ...entry,
      manifestFingerprint: bad.resources
        ? fingerprintManifest(bad)
        : entry.manifestFingerprint,
    };
    assert.equal(
      validate(
        { ...index, profiles: [pinned] },
        origin,
        new Map([[entry.manifestUrl, bad]]),
      ).valid,
      false,
    );
  }
});

test("rejects malformed, ambiguous or extended indexes", () => {
  for (const bad of [
    { ...index, schemaVersion: 2 },
    { ...index, generation: 1 },
    { ...index, profiles: [] },
    ...[
      { profileId: "bad id" },
      { manifestUrl: null },
      { manifestFingerprint: "a".repeat(64) },
      { route: "manual" },
    ].map((change) => ({ ...index, profiles: [{ ...entry, ...change }] })),
  ]) {
    assert.equal(validate(bad, origin, documents).valid, false);
  }
});

test("distinct versioned URLs cannot repeat a profile ID", () => {
  const other = { ...entry, manifestUrl: `${origin}/other.json` };
  const result = validate(
    { ...index, profiles: [entry, other] },
    origin,
    new Map([...documents, [other.manifestUrl, manifest]]),
  );
  assert.deepEqual(
    result.errors.map((error) => error.code),
    ["profile.id.duplicate"],
  );
});

for (const host of ["192.0.2.1", "198.51.100.42", "203.0.113.254"]) {
  test(`rejects documentation IPv4 address ${host} on the index origin`, () => {
    const indexOrigin = `https://${host}`;
    const manifestUrl = `${indexOrigin}/default-1.json`;
    const result = validate(
      { ...index, profiles: [{ ...entry, manifestUrl }] },
      indexOrigin,
      new Map([[manifestUrl, manifest]]),
    );
    assert.deepEqual(
      result.errors.map((error) => error.code),
      ["profile.url.invalid"],
    );
  });
}

test("rejects unsafe and mutable discovery URLs even for matching content", () => {
  for (const [manifestUrl, expectedOrigin = origin] of [
    ["https://other.example.com/file.json"],
    [`${origin}:4433/file.json`],
    ["http://play.example.com/file.json"],
    ["https://user@play.example.com/file.json"],
    [`${entry.manifestUrl}#`],
    ["/default-1.json"],
    [`${origin}/.well-known/minecraft-setup-manager/manifest.json`],
    ...[
      "localhost.",
      "foo.local",
      "127.1",
      "8.8.8.8.",
      "198.18.0.1",
      "[2001:db8::1]",
      "10.0.0.1",
      "169.254.1.1",
      "224.0.0.1",
      "[::1]",
      "[fe90::1]",
      "[ff02::1]",
      "[::ffff:192.168.1.1]",
    ].map((host) => [
      `https://${host}/file.json`,
      new URL(`https://${host}`).origin,
    ]),
  ]) {
    const result = validate(
      { ...index, profiles: [{ ...entry, manifestUrl }] },
      expectedOrigin,
      new Map([[manifestUrl, manifest]]),
    );
    assert.equal(result.valid, false, manifestUrl);
  }
});
