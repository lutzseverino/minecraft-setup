import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import test from "node:test";

test("Tauri commands leave the window thread before doing I/O", () => {
  const dir = new URL("../src-tauri/src/commands/", import.meta.url);
  for (const file of readdirSync(dir).filter((name) => name.endsWith(".rs"))) {
    const source = readFileSync(new URL(file, dir), "utf8");
    const commands = /#\[tauri::command(.*?)\]\s*(?:pub )?(async )?fn (\w+)/g;
    for (const [, options, asyncFn, name] of source.matchAll(commands)) {
      assert.ok(
        asyncFn || options.includes("async"),
        `${name} runs on the window thread`,
      );
    }
  }
});
