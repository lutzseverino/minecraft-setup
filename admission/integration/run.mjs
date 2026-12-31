import { spawn } from "node:child_process";
import { once } from "node:events";
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";
import { configure } from "../../publisher/integration/publisher.mjs";
import { prepare, Server } from "../../publisher/integration/server.mjs";
import { groups } from "./scenarios.mjs";

const string = { type: "string" };
const { values: options } = parseArgs({
  options: {
    plugin: string,
    "setup-plugin": string,
    artifacts: string,
    java: string,
    catalog: string,
    "server-template": string,
    group: string,
    "accept-eula": { type: "boolean" },
  },
});
const java =
  options.java ??
  (process.env.JAVA_25_HOME && join(process.env.JAVA_25_HOME, "bin/java"));
if (
  !java ||
  !options.plugin ||
  !options["setup-plugin"] ||
  !options.artifacts ||
  !options["accept-eula"]
)
  throw new Error(
    "Expected --plugin <admission jar> --setup-plugin <publisher jar> --artifacts <dir> --accept-eula and --java <path> or JAVA_25_HOME",
  );

if (options.group) await runGroup(options.group);
else {
  // Fill the shared artifact cache once, before the groups read it together.
  const cache = mkdtempSync(join(tmpdir(), "paper-admission-cache-"));
  try {
    await prepare(
      cache,
      { artifacts: options.artifacts },
      AbortSignal.timeout(300000),
    );
  } finally {
    rmSync(cache, { recursive: true, force: true });
  }
  const results = await Promise.all(
    Object.keys(groups).map(async (group) => {
      const child = spawn(
        process.execPath,
        [
          fileURLToPath(import.meta.url),
          ...process.argv.slice(2),
          "--group",
          group,
        ],
        { stdio: "inherit" },
      );
      return (await once(child, "exit"))[0];
    }),
  );
  if (results.some((code) => code !== 0)) process.exitCode = 1;
}

async function runGroup(name) {
  const group = groups[name];
  if (!group) throw new Error(`Unknown group: ${name}`);
  const dir = mkdtempSync(join(tmpdir(), `paper-admission-${name}-`));
  const signal = AbortSignal.timeout(300000);
  const catalogPath =
    options.catalog ??
    fileURLToPath(
      new URL("../src/main/resources/messages.json", import.meta.url),
    );
  const log = [];
  let server;
  try {
    const port = await prepare(
      dir,
      { ...options, plugin: group.setup ? options["setup-plugin"] : undefined },
      signal,
    );
    const publisher = group.setup && (await configure(dir, undefined, port));
    copyFileSync(options.plugin, join(dir, "plugins/MinecraftAdmission.jar"));
    const data = join(dir, "plugins/MinecraftAdmission");
    mkdirSync(data, { recursive: true });
    if (options.catalog) copyFileSync(catalogPath, join(data, "messages.json"));
    if (group.authmeDialogs) {
      const path = join(dir, "plugins/AuthMe/config.yml");
      const config = readFileSync(path, "utf8");
      writeFileSync(
        path,
        config.replace(/(preJoin:\s+enable: )false/, "$1true"),
      );
    }
    const world = {
      dir,
      data,
      publisher,
      catalog: JSON.parse(readFileSync(catalogPath, "utf8")),
      secrets: new Set(),
      get server() {
        return server;
      },
      async start() {
        server = new Server(dir, resolve(java), port);
        await server.ready();
        return server;
      },
      async stop() {
        await server?.stop();
        if (server) log.push(...server.lines);
        const latest = join(dir, "logs/latest.log");
        if (server && existsSync(latest))
          log.push(...readFileSync(latest, "utf8").split(/\r?\n/));
        server = undefined;
      },
    };
    await world.start();
    await group.run(world);
    await world.stop();
    const trace = log.find((line) =>
      /\bat .*(minecraftadmission|MinecraftAdmission.*\.jar)/.test(line),
    );
    if (trace)
      throw new Error(`Expected no plugin stack trace, actual ${trace}`);
    const compact = (text) => text.replaceAll("-", "");
    for (const secret of world.secrets)
      if (log.some((line) => compact(line).includes(compact(secret))))
        throw new Error("Expected no player-issued code in the server log");
    console.log(
      `PASS ${name}: no stack trace or player-issued code in the log`,
    );
  } catch (error) {
    console.error(`FAIL ${name}: ${error.message}`);
    if (server)
      console.error(
        server.lines
          .filter((line) => /admission|ERROR/i.test(line))
          .slice(-15)
          .join("\n"),
      );
    process.exitCode = 1;
  } finally {
    await server?.stop();
    rmSync(dir, { recursive: true, force: true });
  }
}
