import assert from "node:assert/strict";
import { copyFileSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { basename, join } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { isDeepStrictEqual } from "node:util";
import { freePort } from "./server.mjs";

const fixtures = new URL(
  "../../protocol/fixtures/approved-profiles/",
  import.meta.url,
);
const discovery = "/.well-known/minecraft-setup-manager";
const managerUrl = "https://example.org/setup";
const readJson = (path) => JSON.parse(readFileSync(path, "utf8"));

function stage(dir, generation) {
  const { profiles } = readJson(new URL(`${generation}.json`, fixtures));
  for (const { profileId, manifestUrl } of profiles) {
    copyFileSync(
      new URL(basename(manifestUrl), fixtures),
      join(dir, `${profileId}.json`),
    );
  }
  return profiles.map(({ profileId, manifestFingerprint }) => ({
    profileId,
    manifestFingerprint,
  }));
}

export async function configure(dir, customCatalog, gamePort) {
  const data = join(dir, "plugins/MinecraftSetupPublisher");
  mkdirSync(data, { recursive: true });
  let port = await freePort();
  while (port === gamePort) port = await freePort();
  const catalog = customCatalog ?? new URL("./catalog.json", import.meta.url);
  copyFileSync(catalog, join(data, "catalog.json"));
  const expected = stage(data, "g1");
  writeFileSync(
    join(data, "config.yml"),
    `profiles:
  public-url: https://example.org${discovery}/profiles.json
  sources:
${expected.map((p) => `    - ${p.profileId}.json`).join("\n")}
gate:
  mode: enforce
  authme: true
  failure-policy: deny
  challenge-ttl: 10m
http:
  enabled: true
  bind-address: 127.0.0.1
  port: ${port}
  trust-forwarded-for: true
messages:
  catalog: catalog.json
  setup-manager-url: ${managerUrl}
`,
  );
  return {
    data,
    initial: expected,
    catalog: readJson(catalog),
    endpoint: `http://127.0.0.1:${port}${discovery}`,
  };
}

async function request(url, body) {
  const response = await fetch(url, {
    redirect: "error",
    signal: AbortSignal.timeout(5000),
    ...(body && {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Forwarded-For": "192.0.2.1",
      },
      body: JSON.stringify(body),
    }),
  }).catch((error) => {
    throw new Error(
      `expected publisher response at ${url}, actual ${error.cause?.message ?? error.message}`,
      { cause: error },
    );
  });
  const raw = await response.text();
  try {
    return { status: response.status, body: JSON.parse(raw) };
  } catch {
    throw new Error(
      `Expected JSON from ${url}, actual ${response.status} ${raw.slice(0, 512)}`,
    );
  }
}

export async function publish(server, publisher, generation) {
  const expected =
    generation === "g1" ? publisher.initial : stage(publisher.data, generation);
  server.send("setuppublisher publish");
  // The HTTP index is the externally observable publication barrier.
  const deadline = Date.now() + 10000;
  for (;;) {
    const { status, body } = await request(
      `${publisher.endpoint}/profiles.json`,
    );
    if (status === 200) {
      assert.ok(
        Array.isArray(body.profiles),
        `expected profile index, actual ${JSON.stringify(body)}`,
      );
      const pairs = body.profiles.map(
        ({ profileId, manifestUrl, manifestFingerprint }) => {
          assert.match(manifestUrl, /^https:\/\//);
          return { profileId, manifestFingerprint };
        },
      );
      if (isDeepStrictEqual(pairs, expected)) return pairs;
      if (Date.now() >= deadline) assert.deepEqual(pairs, expected);
    } else if (status !== 404 || Date.now() >= deadline) {
      throw new Error(
        `Expected HTTP 200, actual ${status} ${JSON.stringify(body)}`,
      );
    }
    await delay(150);
  }
}

export async function attest(publisher, challenge, pair, status = 200, code) {
  const response = await request(`${publisher.endpoint}/attestations`, {
    protocolVersion: 1,
    challenge,
    ...pair,
    client: { name: "minecraft-setup-manager", version: "0.2.0" },
  });
  const actual = response.body;
  if (response.status !== status)
    throw new Error(
      `Expected HTTP ${status} ${code ?? "accepted"}, actual ${response.status} ${JSON.stringify(actual)}`,
    );
  if (code) assert.equal(actual.code, code);
  else {
    assert.equal(actual.status, "accepted");
    assert.equal(actual.manifestFingerprint, pair.manifestFingerprint);
  }
}

export const challenge =
  /\b(?:[0-9A-HJKMNP-TV-Z]{4}-?){3}[0-9A-HJKMNP-TV-Z]{4}\b/i;

export function verifyKick(catalog, locale, key, kick) {
  const { clientLocalePrefixes, otherwise } = catalog.localeResolution;
  const language = clientLocalePrefixes[locale.split("_")[0]] ?? otherwise;
  const message = catalog.messages[key];
  const code = kick.text.match(challenge)?.[0];
  const template = message[language].replaceAll("{url}", managerUrl);
  const expected = `${catalog.style.prefix}\n${template}`;
  if (!code) throw new Error(`Expected ${expected}, actual ${kick.text}`);
  assert.equal(kick.text, expected.replaceAll("{code}", code));
  const colors = kick.spans.map((span) => span.color?.toLowerCase());
  assert.equal(colors[0], catalog.style.tones.brand.toLowerCase());
  assert.ok(
    colors.includes(catalog.style.tones[message.tone].toLowerCase()),
    `Expected ${message.tone} tone, actual ${JSON.stringify(kick.spans)}`,
  );
  return code;
}
