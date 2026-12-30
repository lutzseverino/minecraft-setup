import {
  existsSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { parseArgs } from "node:util";
import { configure } from "./publisher.mjs";
import { gateTest, selfTest } from "./scenarios.mjs";
import { prepare, Server } from "./server.mjs";

const string = { type: "string" };
const flag = { type: "boolean" };
const { values: options } = parseArgs({
  options: {
    plugin: string,
    artifacts: string,
    java: string,
    "accept-eula": flag,
    "self-test": flag,
    "server-template": string,
    "keep-logs": flag,
    catalog: string,
  },
});
const java =
  options.java ??
  (process.env.JAVA_25_HOME && join(process.env.JAVA_25_HOME, "bin/java"));
if (
  !java ||
  !options.artifacts ||
  !options["accept-eula"] ||
  Boolean(options.plugin) === Boolean(options["self-test"])
)
  throw new Error(
    "Expected (--plugin <jar> | --self-test) --artifacts <dir> --accept-eula and --java <path> or JAVA_25_HOME",
  );

const dir = mkdtempSync(join(tmpdir(), "paper-gate-"));
const controller = new AbortController();
let server;
function interrupt() {
  controller.abort();
  server?.child.kill();
  process.exitCode = 1;
}
process.on("SIGINT", interrupt);
process.on("SIGTERM", interrupt);
const failures = [];
let phase = "prepare disposable Paper server";
try {
  const port = await prepare(dir, options, controller.signal);
  const publisher =
    options.plugin && (await configure(dir, options.catalog, port));
  controller.signal.throwIfAborted();
  phase = "start Paper with AuthMe and LuckPerms";
  server = new Server(dir, resolve(java), port);
  await server.ready();
  if (publisher) {
    phase = "start Minecraft Setup Publisher";
    const failure = server.lines.find((line) =>
      line.includes("Could not start Minecraft Setup Publisher:"),
    );
    if (failure) throw new Error(failure);
  }
  phase = null;
  if (publisher) await gateTest(server, publisher);
  else await selfTest(server);
} catch (error) {
  failures.push(
    phase ? `expected to ${phase}, actual ${error.message}` : error.message,
  );
} finally {
  try {
    await server?.stop();
    if (server) audit(server);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

if (failures.length) {
  console.error(failures.map((failure) => `FAIL ${failure}`).join("\n"));
  process.exitCode = 1;
}

function audit(server) {
  const latest = join(dir, "logs/latest.log");
  const logs = { console: server.lines };
  if (existsSync(latest))
    logs.latest = readFileSync(latest, "utf8").split(/\r?\n/);
  const traces =
    /\bat .*?(?:fr\.xephi\.authme|com\.lutzseverino\.minecraftsetup|AuthMe.*?\.jar|MinecraftSetupPublisher.*?\.jar)/i;
  const compact = (value) => value.replaceAll("-", "").toUpperCase();
  const codes = Array.from(server.codes, compact);
  const stamp = Date.now();
  let clean = true;
  let privateCodes = true;
  for (const [source, lines] of Object.entries(logs)) {
    if (options["keep-logs"]) {
      const path = join(options.artifacts, `paper-${stamp}-${source}.log`);
      writeFileSync(path, lines.join("\n"));
      console.log(path);
    }
    for (const [index, line] of lines.entries()) {
      const location = `${source} line ${index + 1}`;
      if (traces.test(line)) {
        clean = false;
        failures.push(
          `stack traces (${location}): expected no AuthMe or publisher frame, actual ${line}`,
        );
      }
      const normalized = compact(line);
      if (codes.some((code) => normalized.includes(code))) {
        privateCodes = false;
        failures.push(
          `challenge privacy (${location}): expected no issued code, actual ${line}`,
        );
      }
    }
  }
  if (clean) console.log("PASS no AuthMe or publisher stack traces");
  if (privateCodes && codes.length)
    console.log(`PASS no issued codes in server log (${codes.length} checked)`);
}
