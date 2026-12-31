import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { once } from "node:events";
import {
  copyFileSync,
  cpSync,
  existsSync,
  mkdirSync,
  readFileSync,
  writeFileSync,
} from "node:fs";
import { createServer } from "node:net";
import { join } from "node:path";
import { createInterface } from "node:readline";
import { stripVTControlCharacters } from "node:util";

const paper = "paper-26.3-244.jar";
const paperHash =
  "9601f9a26a2a52a0f2c807cf1abf691f96ee4fb287878313b601cebc2c51eabf";
const pins = [
  [
    paper,
    `https://fill-data.papermc.io/v1/objects/${paperHash}/${paper}`,
    paperHash,
  ],
  [
    "AuthMe-6.0.1-Paper.jar",
    "https://cdn.modrinth.com/data/9js4IEHC/versions/fPuH4uYs/AuthMe-6.0.1-Paper.jar",
    "7704335e9e73a634d9d926344f77897f4c74f78f82453a59f5aa0f8d2722450a",
  ],
  [
    "LuckPerms-Bukkit-5.5.71.jar",
    "https://cdn.modrinth.com/data/Vebnzrzj/versions/b0mk8uS6/LuckPerms-Bukkit-5.5.71.jar",
    "49cecb66fa1fd22a133039a490e9c1e5095a238e7cd66eb9d2a16fe6c897550d",
  ],
];

async function install(dir, artifacts, signal) {
  mkdirSync(artifacts, { recursive: true });
  for (const [file, url, expected] of pins) {
    const path = join(artifacts, file);
    const cached = existsSync(path);
    let bytes;
    if (cached) bytes = readFileSync(path);
    else {
      const response = await fetch(url, {
        headers: {
          "user-agent":
            "minecraft-setup-integration/1.0 (https://github.com/lutzseverino/minecraft-setup)",
        },
        signal,
      });
      if (!response.ok)
        throw new Error(`${url}: expected HTTP 200, actual ${response.status}`);
      bytes = Buffer.from(await response.arrayBuffer());
    }
    const hash = createHash("sha256").update(bytes).digest("hex");
    if (hash !== expected)
      throw new Error(`${file}: expected SHA-256 ${expected}, actual ${hash}`);
    if (!cached) writeFileSync(path, bytes, { flag: "wx" });
    writeFileSync(join(dir, file === paper ? "" : "plugins", file), bytes);
  }
}

export async function freePort() {
  const socket = createServer();
  socket.listen(0, "127.0.0.1");
  await once(socket, "listening");
  const { port } = socket.address();
  socket.close();
  await once(socket, "close");
  return port;
}

export async function prepare(dir, options, signal) {
  mkdirSync(join(dir, "plugins/AuthMe"), { recursive: true });
  await install(dir, options.artifacts, signal);
  const template = options["server-template"];
  if (template) {
    for (const folder of [
      "libraries",
      "cache",
      "versions",
      "plugins/LuckPerms/libs",
    ]) {
      const source = join(template, folder);
      if (existsSync(source))
        cpSync(source, join(dir, folder), { recursive: true });
    }
  }
  if (options.plugin)
    copyFileSync(
      options.plugin,
      join(dir, "plugins/MinecraftSetupPublisher.jar"),
    );
  const port = await freePort();
  writeFileSync(join(dir, "eula.txt"), "eula=true\n");
  writeFileSync(
    join(dir, "server.properties"),
    `online-mode=false
white-list=false
server-ip=127.0.0.1
server-port=${port}
level-type=minecraft:flat
generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:grass_block","height":63}],"biome":"minecraft:plains"}
view-distance=2
simulation-distance=2
difficulty=peaceful
`,
  );
  writeFileSync(
    join(dir, "bukkit.yml"),
    "settings:\n  connection-throttle: -1\n",
  );
  writeFileSync(
    join(dir, "plugins/AuthMe/config.yml"),
    `DataSource:
    caching: false
settings:
    sessions:
        enabled: false
    perPlayerLocale: false
    preventOtherCase: true
    restrictions:
        maxRegPerIp: 20
        noTeleport: true
        kickOnWrongPassword: true
        ProtectInventoryBeforeLogIn: false
    registration:
        type: PASSWORD
        secondArg: CONFIRMATION
        messageInterval: 1
        dialog:
            preJoin:
                enable: false
            postJoin:
                enable: false
Email:
    recallPlayers: false
Protection:
    enableAntiBot: false
    geoIpDatabase:
        enabled: false
    quickCommands:
        denyCommandsBeforeMilliseconds: 0
`,
  );
  return port;
}

export class Server {
  lines = [];
  codes = new Set();
  constructor(dir, java, port) {
    this.port = port;
    this.child = spawn(
      java,
      [
        "-Xmx1500m",
        "-XX:ActiveProcessorCount=4",
        "-Dterminal.jline=false",
        "-Dterminal.ansi=false",
        "-jar",
        paper,
        "--nogui",
      ],
      { cwd: dir },
    );
    this.closed = new Promise((resolve) =>
      this.child.once("close", (code) => {
        this.error ??= new Error(
          `Paper exited (${code}): ${this.lines.slice(-8).join("\n")}`,
        );
        this.pending?.();
        resolve();
      }),
    );
    this.child.on("error", (error) => {
      this.error = error;
    });
    this.child.stdin.on("error", (error) => {
      this.error = error;
    });
    for (const input of [this.child.stdout, this.child.stderr]) {
      createInterface({ input }).on("line", (line) => {
        line = stripVTControlCharacters(line);
        this.lines.push(line);
        this.pending?.(line);
      });
    }
  }
  send(command) {
    if (this.error) throw this.error;
    this.child.stdin.write(`${command}\n`);
  }
  // Scenarios issue one command at a time and await its matching output.
  command(command, expected, timeout = 10000) {
    if (command) this.send(command);
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => this.pending(), timeout);
      this.pending = (line) => {
        if (line !== undefined && !expected.test(line)) return;
        clearTimeout(timer);
        this.pending = null;
        if (line) resolve(line);
        else
          reject(
            this.error ??
              new Error(
                `${command}: expected ${expected}, actual ${this.lines.slice(-6).join("\n")}`,
              ),
          );
      };
    });
  }
  async ready() {
    await this.command("", /Done \(.*\)! For help/, 120000);
    for (const pattern of [
      /AuthMe 6\.0\.1 .*successfully enabled/,
      /LuckPerms.*Successfully enabled/,
      /Running Java 25 /,
    ]) {
      if (!this.lines.some((line) => pattern.test(line)))
        throw new Error(
          `Expected ${pattern}, actual ${this.lines.slice(-8).join("\n")}`,
        );
    }
  }
  async stop() {
    if (this.child.stdin.writable) this.child.stdin.end("stop\n");
    const timer = setTimeout(() => this.child.kill("SIGKILL"), 20000);
    await this.closed;
    clearTimeout(timer);
  }
}
