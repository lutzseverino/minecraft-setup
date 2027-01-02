# Development

Build and validate the protocol, desktop manager, and both Paper plugins together.

## Setup and validation

Use Node.js 24, npm 11.6.2, stable Rust with rustfmt and Clippy, and JDK 21.
Publisher targets Java 17 and admission targets Java 21. Each Maven wrapper
needs POSIX shell (or its Windows wrapper), curl/wget, unzip, and network
access. The manager needs the [Tauri system prerequisites](https://v2.tauri.app/start/prerequisites/).
On Linux, install WebKitGTK 4.1, GTK 3, AppIndicator, librsvg, and patchelf.

From the repository root:

```sh
npm ci
npm ci --prefix protocol
npm ci --prefix manager
npm run check
```

The combined check runs release-routing tests, protocol Biome/tests/fixtures,
manager frontend/scripts/typecheck/build, Rust formatting/tests/strict Clippy,
and Maven formatting, convergence, architecture, tests and packaging for both plugins.
Each runs in its component directory and uses its own lockfile. The root has
no runtime dependencies and does not combine component package graphs.

Use `npm run check:protocol`, `npm run check:manager`,
`npm run check:publisher`, or `npm run check:admission` for a component.
`npm run check:node` runs the Node and frontend checks alone.
Protocol JavaScript has no separate typecheck;
manager TypeScript is checked by its canonical npm check. Run `npm run format`
inside protocol or manager to apply their existing Biome formatting.

For interactive development, run `npm run tauri:dev` or `npm run dev` from
`manager/`. After verification, find the plugin JARs under `publisher/target/`
and `admission/target/`. The manager and publisher use the single sibling `protocol/`
tree. No submodule setup is required. Normative schemas/specification remain language-neutral.

CI retains `Validate protocol` for protocol checks and `PR metadata` for
pull request text validation.
Separate admission, publisher and manager jobs run the component checks. Manager CI builds
macOS Apple Silicon, macOS Intel, Linux x64 and Windows x64 bundles. Linux
source validation alone does not establish native signed-release acceptance.

Run `node operations/repo-canon.mjs check` to validate documentation links and indexes.

### Agent sandbox

The `Sandbox image` GitHub Actions job builds `.scriptorium/Dockerfile` from
stdin without a build context when the Dockerfile or workflow changes.
The image supplies Node.js 24/npm 11.6.2, JDK 21, stable Rust with rustfmt
and Clippy, and Linux Tauri prerequisites. The sandbox verifier adds a pinned
agent layer and installs dependencies as the unprivileged `agent` user in
a fresh checkout. The Maven wrapper downloads its own Maven distribution.

On a Mac with Docker Desktop, verify a reviewed full head SHA with
`bash docs/development/verify-agent-sandbox.sh <SHA>`. The script clones that
revision into a fresh directory, builds both layers without a build context
and runs the checks as `agent`. It prints the image digest, head, identity and
per-check exit codes, then removes its checkout, container and image tags.
No provider credentials are needed.

The verifier prefers `.scriptorium/Dockerfile` and also supports reviewed
pre-update revisions that still use `.factory/Dockerfile`. It fails explicitly
if neither Dockerfile exists. Run `npm test` to check both input layouts and
missing-input rejection without Docker or network access; those tests do not
build an image or run the component checks in a container.

## Index

- [Conformance guides](how-to/README.md): run the protocol suite.
- [Document templates](templates/README.md): starting points for maintained documentation.
- [Component releases](component-releases.md): independent tags, artifacts and verification.
- [Import history](import-history.md): preserved ancestry and historical reference handling.
- [Agent sandbox verification](verify-agent-sandbox.sh): build the combined image and run canonical checks as its agent user.
