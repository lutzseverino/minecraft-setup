import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { basename, join } from "node:path";
import test from "node:test";

import { prepareRelease } from "./release-github.mjs";

async function setup(t, component) {
  const root = await mkdtemp(join(tmpdir(), "publish-"));
  t.after(() => rm(root, { recursive: true, force: true }));
  const directory = join(root, component);
  await mkdir(directory);
  await writeFile(join(directory, "CHANGELOG.md"), "## 0.2.0\n\n- Fix.\n");
  await writeFile(join(directory, "package.json"), '{"version":"0.2.0"}');
  await writeFile(
    join(directory, "pom.xml"),
    "<project><version>0.2.0</version></project>",
  );
  const tag = `${component}-v0.2.0`;
  const release = { assets: [], isDraft: true, databaseId: 123 };
  let exists = false;
  function gh(command, ...args) {
    if (command === "api") return exists ? JSON.stringify(release.isDraft) : "";
    const [action, name, ...flags] = args;
    assert.equal(command, "release");
    assert.equal(name, tag);
    if (action === "view") return JSON.stringify(release);
    assert.ok(release.isDraft, "public releases must never be edited");
    if (action === "upload") {
      assert.ok(flags.includes("--clobber"));
      for (const asset of flags.slice(0, 2)) {
        const name = basename(asset);
        release.assets = release.assets.filter((item) => item.name !== name);
        release.assets.push({ name, size: 3, state: "uploaded" });
      }
      return;
    }
    assert.ok(flags.includes("--verify-tag"));
    release.title = flags[flags.indexOf("--title") + 1];
    release.notesFile = flags[flags.indexOf("--notes-file") + 1];
    if (action === "create") {
      assert.equal(exists, false);
      exists = true;
      assert.ok(flags.includes("--draft"));
    } else if (flags.includes("--draft")) {
      assert.equal(action, "edit");
      assert.ok(exists);
    } else {
      assert.equal(action, "edit");
      assert.ok(flags.includes("--draft=false"));
      assert.ok(flags.includes("--latest=false"));
      release.isDraft = false;
    }
  }
  return {
    release,
    directory,
    run: () => prepareRelease(component, tag, join(root, "notes.md"), gh, root),
  };
}

test("protocol publication uses the changelog and retries without editing a public release", async (t) => {
  const { run, release } = await setup(t, "protocol");
  await run();
  assert.equal(release.isDraft, false);
  assert.equal(release.title, "Minecraft Setup Protocol 0.2.0");
  assert.equal(await readFile(release.notesFile, "utf8"), "- Fix.");
  await run();
});

test("manager reuses one draft ID and skips uploads after publication", async (t) => {
  const { run, release } = await setup(t, "manager");
  assert.equal(await run(), 123);
  release.title = "Old draft";
  assert.equal(await run(), 123);
  assert.equal(release.title, "Minecraft Setup Manager 0.2.0");
  assert.equal(await readFile(release.notesFile, "utf8"), "- Fix.");
  release.isDraft = false;
  assert.equal(await run(), undefined);
});

for (const [component, title, jar] of [
  [
    "publisher",
    "Minecraft Setup Publisher",
    "MinecraftSetupPublisher-0.2.0.jar",
  ],
  ["admission", "Minecraft Admission", "MinecraftAdmission-0.2.0.jar"],
]) {
  test(`${component} resumes a partial draft and publishes exactly the JAR and checksum once`, async (t) => {
    const { run, directory, release } = await setup(t, component);
    const target = join(directory, "target");
    await mkdir(target);
    await writeFile(join(target, jar), "abc");
    release.assets.push({ name: "unexpected" });
    await assert.rejects(run(), /assets/);
    assert.ok(release.isDraft);
    release.assets = release.assets.filter((item) => item.name === jar);
    await run();
    assert.equal(release.isDraft, false);
    assert.equal(release.title, `${title} 0.2.0`);
    assert.deepEqual(
      release.assets.map(({ name }) => name),
      [jar, `${jar}.sha256`],
    );
    assert.equal(
      await readFile(join(target, `${jar}.sha256`), "utf8"),
      `ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad  ${jar}\n`,
    );
    await run();
  });
}
