import { readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { pathToFileURL } from "node:url";

const manifests = {
  protocol: "package.json",
  manager: "package.json",
  publisher: "pom.xml",
  admission: "pom.xml",
};

export const versionPattern = /^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/;

export function parseReleaseTag(component, tag) {
  if (!Object.hasOwn(manifests, component)) {
    throw new Error(`Unknown release component: ${component}.`);
  }
  const prefix = `${component}-v`;
  const version = tag?.slice(prefix.length);
  if (!tag?.startsWith(prefix) || !versionPattern.test(version)) {
    throw new Error(
      `Release tag must use ${component}-vMAJOR.MINOR.PATCH: ${tag}.`,
    );
  }
  return version;
}

export async function checkReleaseVersion(
  component,
  tag,
  notesFile,
  root = join(import.meta.dirname, ".."),
) {
  const version = parseReleaseTag(component, tag);
  const directory = join(root, component);
  const manifest = manifests[component];
  const source = await readFile(join(directory, manifest), "utf8");
  const expected =
    manifest === "pom.xml"
      ? source.match(/<version>([^<]+)<\/version>/)?.[1]
      : JSON.parse(source).version;
  if (version !== expected) {
    throw new Error(
      `Release tag ${tag} does not match ${component} version ${expected}.`,
    );
  }

  const changelog = await readFile(join(directory, "CHANGELOG.md"), "utf8");
  const sections = changelog
    .split(/^(?=##[ \t])/m)
    .map((section) => section.split(/\r?\n/))
    .filter(([heading]) => heading.trimEnd() === `## ${version}`);
  const lines = sections[0]?.slice(1) ?? [];
  const first = lines.findIndex((line) => line.trim());
  if (sections.length !== 1 || first === -1) {
    throw new Error(
      `${component}/CHANGELOG.md must have one non-empty "## ${version}" section.`,
    );
  }
  if (notesFile) {
    const last = lines.findLastIndex((line) => line.trim());
    await writeFile(notesFile, lines.slice(first, last + 1).join("\n"));
  }
  return version;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  const [component, tag, notesFile] = process.argv.slice(2);
  const version = await checkReleaseVersion(component, tag, notesFile);
  console.log(`${component} release ${version} is consistent.`);
}
