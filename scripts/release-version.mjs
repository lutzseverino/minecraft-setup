import { appendFile, readFile } from "node:fs/promises";
import { pathToFileURL } from "node:url";

const manifests = {
  protocol: "package.json",
  manager: "package.json",
  publisher: "pom.xml",
  admission: "pom.xml",
};

export function parseReleaseTag(component, tag) {
  if (!Object.hasOwn(manifests, component)) {
    throw new Error(`Unknown release component: ${component}.`);
  }
  const match = new RegExp(
    `^${component}-v((?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*))$`,
  ).exec(tag);
  if (!match) {
    throw new Error(
      `Release tag must use ${component}-vPROJECT.MAJOR.MINOR: ${tag}.`,
    );
  }
  return match[1];
}

export async function checkReleaseVersion(component, tag) {
  const version = parseReleaseTag(component, tag);
  const root = new URL("../", import.meta.url);
  const manifest = manifests[component];
  const source = await readFile(
    new URL(`${component}/${manifest}`, root),
    "utf8",
  );
  const expected =
    manifest === "pom.xml"
      ? source.match(/<version>([^<]+)<\/version>/)?.[1]
      : JSON.parse(source).version;
  if (version !== expected) {
    throw new Error(
      `Release tag ${tag} does not match ${component} version ${expected}.`,
    );
  }
  return { number: version, prerelease: version.startsWith("0.") };
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  const [component, tag] = process.argv.slice(2);
  const result = await checkReleaseVersion(component, tag);
  console.log(`${component} release ${result.number} is consistent.`);
  if (process.env.GITHUB_OUTPUT) {
    await appendFile(
      process.env.GITHUB_OUTPUT,
      `number=${result.number}\nprerelease=${result.prerelease}\n`,
    );
  }
}
