import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { offlineId } from "../../publisher/integration/client.mjs";
import { challenge } from "../../publisher/integration/publisher.mjs";
import { Guest, nodes, plain } from "./client.mjs";

const password = "LocalFixture82";
const wrong = "00000-00000-00000-00000";
const code = /(?:[0-9A-HJKMNP-TV-Z]{5}-){3}[0-9A-HJKMNP-TV-Z]{5}/;

async function check(label, run) {
  try {
    const result = await run();
    console.log("PASS", label);
    return result;
  } catch (error) {
    throw new Error(`${label}: ${error.message}`, { cause: error });
  }
}

function text(world, key, values = {}, locale) {
  const { catalog } = world;
  const { clientLocalePrefixes, otherwise } = catalog.localeResolution;
  const prefix = Object.keys(clientLocalePrefixes)
    .filter((candidate) => locale?.toLowerCase().startsWith(candidate))
    .sort((a, b) => b.length - a.length)[0];
  // No client locale is known when a login is refused.
  const language = locale
    ? (clientLocalePrefixes[prefix] ?? otherwise)
    : catalog.defaultLocale;
  return Object.entries(values).reduce(
    (result, [name, value]) => result.replaceAll(`{${name}}`, value),
    catalog.messages[key][language],
  );
}

async function visit(world, name, run, locale = "en_GB") {
  const guest = new Guest(world.server.port, name, locale);
  try {
    return await run(guest);
  } finally {
    guest.close();
    await delay(300);
  }
}

async function refused(world, guest, key, locale) {
  const { text: actual } = await guest.kick();
  assert.equal(
    actual,
    `${world.catalog.style.prefix}\n${text(world, key, {}, locale)}`,
  );
  assert.doesNotMatch(actual, challenge);
}

/** Issues from the console, which is the only place that prints a code. */
async function invite(world, command) {
  const line = await world.server.command(`invite ${command}`, code);
  return line.match(code)[0];
}

async function register(guest) {
  await guest.prompt("/register", 1);
  guest.command(`register ${password} ${password}`);
}

async function login(guest) {
  await guest.prompt("/login", 1);
  guest.command(`login ${password}`);
}

async function enter(world, guest, value, locale = "en_GB") {
  const dialog = await guest.dialog();
  assert.equal(
    plain(dialog.title),
    text(world, "invite.code-title", {}, locale),
  );
  guest.answer(dialog, value);
}

function welcomed(world, guest, name, locale = "en_GB") {
  return guest.message(
    text(world, "invite.accepted", { player: name }, locale),
  );
}

function whitelist(world) {
  return JSON.parse(readFileSync(join(world.dir, "whitelist.json"), "utf8"));
}

async function mirrored(world, names) {
  const expected = [...names].sort();
  let actual;
  for (let i = 0; i < 20; i++) {
    actual = whitelist(world)
      .map((entry) => entry.name)
      .sort();
    if (JSON.stringify(actual) === JSON.stringify(expected)) break;
    await delay(100);
  }
  assert.deepEqual(actual, expected);
  for (const { name, uuid } of whitelist(world))
    assert.equal(uuid, offlineId(name));
}

async function join_(world, name, command = `create ${name}`) {
  const value = await invite(world, command);
  await visit(world, name, async (guest) => {
    await enter(world, guest, value);
    await register(guest);
    await welcomed(world, guest, name);
  });
}

async function gate(world) {
  await check("an uninvited name is refused before configuration", () =>
    visit(world, "Stranger", async (guest) => {
      await refused(world, guest, "invite.required");
      assert.equal(guest.dialogs.length, 0);
    }),
  );
  let value = await invite(world, "create Invited");
  await check("a wrong code is refused and grants nothing", async () => {
    await visit(world, "Invited", async (guest) => {
      await enter(world, guest, wrong);
      await refused(world, guest, "invite.code-invalid", "en_GB");
      assert.equal(guest.joined, undefined);
    });
    await mirrored(world, []);
  });
  await check("two connections with one name cannot share a proof", () =>
    visit(world, "Invited", async (squatter) => {
      await squatter.dialog();
      await visit(world, "Invited", async (guest) => {
        await enter(world, guest, wrong);
        await refused(world, guest, "invite.code-invalid", "en_GB");
      });
      assert.equal(squatter.joined, undefined);
    }),
  );
  await check("a code entered before cancellation does not admit", () =>
    visit(world, "Invited", async (guest) => {
      await enter(world, guest, value);
      await guest.prompt("/register", 1);
      await mirrored(world, []);
      world.server.send("invite cancel Invited");
      await delay(500);
      guest.command(`register ${password} ${password}`);
      // The setup gate runs later in the same event and must stay silent.
      await refused(world, guest, "invite.required", "en_GB");
    }),
  );
  value = await invite(world, "create Invited");
  await check(
    "a valid code admits at login, then the setup gate runs",
    async () => {
      await visit(world, "Invited", async (guest) => {
        await enter(world, guest, value.toLowerCase().replaceAll("-", " "));
        await login(guest);
        await welcomed(world, guest, "Invited");
        assert.match((await guest.kick()).text, challenge);
      });
      await mirrored(world, ["Invited"]);
    },
  );
  await check("a member is not asked again", () =>
    visit(world, "Invited", async (guest) => {
      await login(guest);
      assert.match((await guest.kick()).text, challenge);
      assert.equal(guest.dialogs.length, 0);
    }),
  );
}

async function people(world) {
  async function sign(guest, count) {
    guest.answer(await guest.dialog(count), password);
  }
  async function grant(name, node) {
    await world.server.command(
      `lp user ${offlineId(name)} permission set ${node} true`,
      /\[LP\] Set .* to true/,
    );
  }
  const ownerCode = await invite(world, "create Owner");
  await check("the code is asked before AuthMe's dialog", () =>
    visit(world, "Owner", async (owner) => {
      await enter(world, owner, ownerCode);
      const second = await owner.dialog(2);
      assert.notEqual(
        plain(second.title),
        text(world, "invite.code-title", {}, "en_GB"),
      );
      await sign(owner, 2);
      await welcomed(world, owner, "Owner");
      await grant("Owner", "maresmemc.invitation.issue");
      await grant("Owner", "maresmemc.invitation.manage");

      async function issue(command, key, values) {
        const seen = owner.chat.length;
        owner.command(command);
        const template = text(world, key, values, "en_GB");
        await owner.message(template);
        const copy = () =>
          owner.chat
            .slice(seen)
            .flatMap((message) => [...nodes(message)])
            .find((node) => node.action === "copy_to_clipboard");
        await owner.wait("copy action", copy);
        const secret = copy().value;
        assert.match(secret, code);
        world.secrets.add(secret);
        for (const message of owner.chat.slice(seen)) {
          const visible = JSON.stringify(message, (key, inner) =>
            /^click_?event$/i.test(key) ? undefined : inner,
          );
          assert.doesNotMatch(visible, code);
        }
        return secret;
      }

      const friendCode = await check(
        "a player copies a code, never sees it",
        () =>
          issue("invite create Friend", "invite.code-issued", {
            player: "Friend",
          }),
      );
      await visit(
        world,
        "Friend",
        async (friend) => {
          await enter(world, friend, friendCode, "ca_ES");
          await sign(friend, 2);
          await welcomed(world, friend, "Friend", "ca_ES");
          await grant("Friend", "maresmemc.invitation.issue");
          await issue("invite create Other", "invite.code-issued", {
            player: "Other",
          });
          await check("an inviter cannot touch others or revoke", async () => {
            friend.command("invite cancel Other");
            await friend.message(
              text(world, "invite.not-found", { player: "Other" }, "ca_ES"),
            );
            friend.command("invite revoke Owner");
            await delay(700);
            assert.equal(owner.disconnect, undefined);
            await mirrored(world, ["Owner", "Friend"]);
          });
          await check("revocation kicks at once", async () => {
            owner.command("invite revoke Friend");
            await refused(world, friend, "invite.membership-revoked", "ca_ES");
            await mirrored(world, ["Owner"]);
          });
        },
        "ca_ES",
      );
      await check("a revoked member is refused", () =>
        visit(world, "Friend", (guest) =>
          refused(world, guest, "invite.required"),
        ),
      );

      await check("recovery moves the membership to the new name", async () => {
        const oldCode = await invite(world, "create OldName");
        await visit(world, "OldName", async (old) => {
          await enter(world, old, oldCode);
          await sign(old, 2);
          await welcomed(world, old, "OldName");
          const secret = await issue(
            "invite recover OldName NewName",
            "invite.code-issued",
            { player: "NewName" },
          );
          await mirrored(world, ["Owner", "OldName"]);
          await visit(world, "NewName", async (renamed) => {
            await enter(world, renamed, secret);
            await sign(renamed, 2);
            await welcomed(world, renamed, "NewName");
            await old.kick();
            await mirrored(world, ["Owner", "NewName"]);
          });
        });
        await visit(world, "OldName", (guest) =>
          refused(world, guest, "invite.required"),
        );
      });
    }),
  );
}

async function restart(world) {
  await join_(world, "Member");
  const pending = await invite(world, "create Pending");
  await world.stop();
  const list = join(world.dir, "whitelist.json");
  writeFileSync(
    list,
    JSON.stringify([
      ...whitelist(world),
      { uuid: offlineId("Leftover"), name: "Leftover" },
    ]),
  );
  await world.start();
  await check("a restart keeps members and invitations", async () => {
    await mirrored(world, ["Member"]);
    await visit(world, "Member", async (guest) => {
      await login(guest);
      await guest.message("Successful login!");
      assert.equal(guest.dialogs.length, 0);
    });
    await visit(world, "Leftover", (guest) =>
      refused(world, guest, "invite.required"),
    );
    await visit(world, "Pending", async (guest) => {
      await enter(world, guest, pending);
      await register(guest);
      await welcomed(world, guest, "Pending");
    });
  });
  await world.stop();
  const records = join(world.data, "admission.json");
  await check("the records name inviters and hold no code", () => {
    const saved = readFileSync(records, "utf8");
    assert.doesNotMatch(saved, code);
    assert.ok(!saved.includes(pending.replaceAll("-", "")));
    for (const expected of ["whitelist-removed", "Leftover", "accepted"])
      assert.ok(
        saved.includes(expected),
        `Expected ${expected} in the records`,
      );
  });
  const damaged = '{"damaged": ';
  writeFileSync(records, damaged);
  await world.start();
  await check(
    "damaged records leave members only, and the file alone",
    async () => {
      await visit(world, "Member", async (guest) => {
        await login(guest);
        await guest.message("Successful login!");
      });
      await visit(world, "Stranger", async (guest) => {
        await guest.kick();
        assert.equal(guest.joined, undefined);
      });
      assert.equal(readFileSync(records, "utf8"), damaged);
    },
  );
}

export const groups = {
  gate: { setup: true, run: gate },
  people: { authmeDialogs: true, run: people },
  restart: { run: restart },
};
