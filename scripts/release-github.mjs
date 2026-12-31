import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { appendFile, readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { checkReleaseVersion } from "./release-version.mjs";

const titles = {
  protocol: "Minecraft Setup Protocol",
  manager: "Minecraft Setup Manager",
  publisher: "Minecraft Setup Publisher",
  admission: "Minecraft Admission",
};

export async function prepareRelease(
  component,
  tag,
  notesFile,
  gh,
  root = join(import.meta.dirname, ".."),
) {
  const version = await checkReleaseVersion(component, tag, notesFile, root);
  const metadata = [
    "--verify-tag",
    "--title",
    `${titles[component]} ${version}`,
    "--notes-file",
    notesFile,
  ];
  // The releases list includes drafts. A failed lookup must stop publication.
  const draft = gh(
    "api",
    "repos/{owner}/{repo}/releases?per_page=100",
    "--paginate",
    "--jq",
    `.[] | select(.tag_name == "${tag}") | .draft`,
  ).trim();
  if (draft === "false") {
    console.log(`Release ${tag} is already public.`);
    return;
  }
  if (draft && draft !== "true")
    throw new Error(`Ambiguous release state for ${tag}.`);
  if (!draft || component === "manager") {
    gh("release", draft ? "edit" : "create", tag, "--draft", ...metadata);
  }

  if (component === "manager") {
    const release = JSON.parse(
      gh("release", "view", tag, "--json", "databaseId,isDraft"),
    );
    if (release.isDraft) return release.databaseId;
    return;
  }

  if (component === "publisher" || component === "admission") {
    const name = `${titles[component].replaceAll(" ", "")}-${version}.jar`;
    const jar = join(root, component, "target", name);
    const bytes = await readFile(jar);
    if (!bytes.length) throw new Error(`Empty JAR: ${name}`);
    const digest = createHash("sha256").update(bytes).digest("hex");
    await writeFile(`${jar}.sha256`, `${digest}  ${name}\n`);
    gh("release", "upload", tag, jar, `${jar}.sha256`, "--clobber");
    const { assets } = JSON.parse(
      gh("release", "view", tag, "--json", "assets"),
    );
    if (
      assets.length !== 2 ||
      ![name, `${name}.sha256`].every((expected) =>
        assets.some(
          (asset) =>
            asset.name === expected &&
            asset.state === "uploaded" &&
            asset.size > 0,
        ),
      )
    ) {
      throw new Error(
        "Expected only the JAR and its checksum as draft assets.",
      );
    }
  }

  gh("release", "edit", tag, "--draft=false", "--latest=false", ...metadata);
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  const [component, tag] = process.argv.slice(2);
  const gh = (...args) =>
    execFileSync("gh", args, {
      encoding: "utf8",
      stdio: ["ignore", "pipe", "inherit"],
    });
  const id = await prepareRelease(
    component,
    tag,
    join(process.env.RUNNER_TEMP, "notes.md"),
    gh,
  );
  if (id) await appendFile(process.env.GITHUB_OUTPUT, `id=${id}\n`);
}
