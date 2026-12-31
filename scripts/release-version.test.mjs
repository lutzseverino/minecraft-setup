import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

import { checkReleaseVersion, parseReleaseTag } from "./release-version.mjs";

const components = ["protocol", "manager", "publisher", "admission"];
for (const component of components) {
  const maven = ["publisher", "admission"].includes(component);
  test(`${component} rejects tags from other components and malformed versions`, () => {
    assert.equal(parseReleaseTag(component, `${component}-v1.2.3`), "1.2.3");
    for (const tag of [
      "v1.2.3",
      "other-v1.2.3",
      `${component}-v01.2.3`,
      `${component}-v1.2`,
      `${component}-v1.2.3-beta.1`,
      `${component}-v1x2x3`,
      ...components
        .filter((name) => name !== component)
        .map((name) => `${name}-v1.2.3`),
    ]) {
      assert.throws(
        () => parseReleaseTag(component, tag),
        /Release tag must use/,
      );
    }
  });

  test(`${component} writes only the section matching its own manifest`, async (t) => {
    const root = await mkdtemp(join(tmpdir(), "release-"));
    t.after(() => rm(root, { recursive: true, force: true }));
    const directory = join(root, component);
    await mkdir(directory);
    const notes = join(root, "notes.md");
    const tag = `${component}-v0.2.0`;
    const changelog = join(directory, "CHANGELOG.md");
    await writeFile(
      join(directory, maven ? "pom.xml" : "package.json"),
      maven
        ? "<project><version>0.2.0</version></project>"
        : '{"version":"0.2.0"}',
    );
    const body =
      "    indented code\n\n- A change\n\n### Details\n\n  Keep **formatting**.";
    await writeFile(
      changelog,
      `# Changes\n\n## 0.2.0\n\n${body}\n\n## 0.1.0\n\nOlder.\n`,
    );
    await checkReleaseVersion(component, tag, notes, root);
    assert.equal(await readFile(notes, "utf8"), body);
    await assert.rejects(
      checkReleaseVersion(component, `${component}-v0.1.0`, notes, root),
      /does not match/,
    );
    for (const invalid of [
      "## 0.2.01\nOther",
      "## 0.2.0 - 2026-01-01\nDated",
      "## 0.2.0\n \n## 0.1.0\nOlder",
      "## 0.2.0\nFirst\n## 0.2.0\nSecond",
    ]) {
      await writeFile(changelog, invalid);
      await assert.rejects(
        checkReleaseVersion(component, tag, notes, root),
        /CHANGELOG.md/,
      );
    }
  });
}

test("unknown components cannot dispatch releases", () => {
  assert.throws(
    () => parseReleaseTag("site", "site-v1.2.3"),
    /Unknown release component/,
  );
});
