import assert from "node:assert/strict";
import { setTimeout as delay } from "node:timers/promises";
import { inspect } from "node:util";
import { offlineId, Player } from "./client.mjs";
import { attest, challenge, publish, verifyKick } from "./publisher.mjs";

const password = "LocalFixture82";
const bypass = "minecraftsetup.bypass";

async function check(label, run) {
  try {
    const result = await run();
    console.log("PASS", label);
    return result;
  } catch (error) {
    if (error.code === "ERR_ASSERTION" && error.generatedMessage) {
      throw new Error(
        `${label}: expected ${inspect(error.expected)} (${error.operator}), actual ${inspect(error.actual)}`,
        { cause: error },
      );
    }
    throw new Error(`${label}: ${error.message}`, { cause: error });
  }
}

export async function selfTest(server) {
  const name = "PaperProof";
  await session(server, name, "register", stay);
  await wrongPassword(server, name);
  await check("exact console kick after login", () =>
    session(server, name, "login", async (player) => {
      await player.message("Successful login!");
      const reason = "Console kick proof » 26.3";
      server.send(`kick ${name} ${reason}`);
      assert.equal((await player.kick()).text, reason);
    }),
  );
  await permissions(server, name);
}

async function permissions(server, name, afterRevocation) {
  const command = `lp user ${offlineId(name)} permission`;
  async function permission() {
    const line = await server.command(
      `${command} check ${bypass}`,
      /\[LP\]\s+Result: /,
    );
    return line.split("Result: ")[1].trim();
  }
  async function grant(duration) {
    await server.command(
      `${command} settemp ${bypass} true ${duration}`,
      /\[LP\] Set minecraftsetup\.bypass to true/,
    );
    assert.equal(await permission(), "true");
    await session(server, name, "login", stay);
  }
  await check("LuckPerms settemp and expiry", async () => {
    await grant("7s");
    const deadline = Date.now() + 15000;
    let state = await permission();
    while (state === "true" && Date.now() < deadline) {
      await delay(400);
      state = await permission();
    }
    assert.match(state, /^(undefined|false)$/);
    await afterRevocation?.();
  });
  await check("LuckPerms unsettemp", async () => {
    await grant("1m");
    await server.command(
      `${command} unsettemp ${bypass}`,
      /\[LP\] Unset temporary permission minecraftsetup\.bypass/,
    );
    assert.match(await permission(), /^(undefined|false)$/);
    await afterRevocation?.();
  });
}

async function stay(player, server, name, action) {
  await player.message(
    action === "register" ? "Successfully registered!" : "Successful login!",
  );
  // Observe a quiet interval for delayed enforcement, then prove delivery.
  await delay(1000);
  server.send(
    `minecraft:tellraw ${name} {text:"still connected",color:"#3fb8af"}`,
  );
  const message = await player.message("still connected");
  assert.equal(message.spans[0].color?.toLowerCase(), "#3fb8af");
  assert.equal(player.disconnect, undefined);
}

function checkUnauthenticated(player) {
  for (const component of [...player.messages, player.disconnect].filter(
    Boolean,
  )) {
    assert.doesNotMatch(component.text, challenge);
    assert.doesNotMatch(
      component.text,
      /Successfully registered|Successful login|Session Reconnection/i,
    );
  }
}

async function wrongPassword(server, name) {
  const start = server.lines.length;
  await session(server, name, "wrong", async (player) => {
    assert.equal((await player.kick()).text, "Wrong password!");
    checkUnauthenticated(player);
    const evidence = server.lines
      .slice(start)
      .filter((line) => line.includes("[AuthMe]") && line.includes(name));
    assert.doesNotMatch(evidence.join("\n"), /logged in/);
  });
}

function session(server, name, action, verify, locale = "en_GB") {
  return check(`${name} ${action} ${locale}`, async () => {
    const player = new Player(server.port, name, locale);
    try {
      const register = action === "register";
      // A repeated prompt proves that an unauthenticated join persists.
      await player.prompt(
        register ? "/register" : "/login",
        action === "login" ? 1 : 2,
      );
      checkUnauthenticated(player);
      assert.equal(player.disconnect, undefined);
      player.command(
        register
          ? `register ${password} ${password}`
          : `login ${action === "wrong" ? "Incorrect82" : password}`,
      );
      return await verify(player, server, name, action);
    } finally {
      player.close();
      // AuthMe can miss its sign-in prompt when a player reconnects at once.
      await delay(300);
      for (const component of [...player.messages, player.disconnect]) {
        for (const code of component?.text.match(new RegExp(challenge, "gi")) ??
          [])
          server.codes.add(code);
      }
    }
  });
}

export async function gateTest(server, publisher) {
  const { catalog } = publisher;
  const name = "BaselineTest";
  function gated(user, action, locale, key = "setup.required") {
    return session(
      server,
      user,
      action,
      async (player) => verifyKick(catalog, locale, key, await player.kick()),
      locale,
    );
  }
  const [baseline, visual] = await check("publish g1", () =>
    publish(server, publisher, "g1"),
  );
  const codes = new Map();
  for (const [user, locale] of [
    [name, "xx_XX"],
    ["Catalan", "ca_ES"],
    ["Valencian", "val_ES"],
    ["English", "en_GB"],
  ]) {
    const code = await gated(user, "register", locale);
    if (user === name) await wrongPassword(server, name);
    const repeated = await gated(user, "login", locale);
    await check(`${user} reuses unexpired code`, () =>
      assert.equal(repeated, code),
    );
    codes.set(user, code);
  }
  await check("redeem g1 baseline after kick", () =>
    attest(publisher, codes.get(name), baseline),
  );
  await check("reject reuse", () =>
    attest(publisher, codes.get(name), baseline, 404, "challenge_invalid"),
  );
  await check("g1 admits baseline player", () =>
    session(server, name, "login", stay),
  );
  await check("reject profile from another manifest", () =>
    attest(
      publisher,
      codes.get("English"),
      { ...baseline, profileId: visual.profileId },
      409,
      "profile_invalid",
    ),
  );
  await check("publish g2", () => publish(server, publisher, "g2"));
  await check("g2 preserves baseline", () =>
    session(server, name, "login", stay),
  );
  const [updated] = await check("publish g3", () =>
    publish(server, publisher, "g3"),
  );
  const code = await check("g3 invalidates baseline", () =>
    gated(name, "login", "en_GB", "setup.outdated"),
  );
  await check("redeem updated baseline", () =>
    attest(publisher, code, updated),
  );
  await check("g3 admits updated player", () =>
    session(server, name, "login", stay),
  );
  // This account never redeemed a code. Only LuckPerms can admit it.
  await permissions(server, "Catalan", () =>
    gated("Catalan", "login", "ca_ES"),
  );
}
