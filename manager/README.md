# Minecraft Setup Manager


Minecraft Setup Manager is a server-agnostic desktop app for players. Enter a
Minecraft server address, review what that server needs, and let the app prepare
an isolated local setup or check an existing game folder. Open it again later to check for server-requested
updates.

> [!IMPORTANT]
> The current `0.x` line is a development release. Installers are not yet
> notarized or signed by a recognized publisher. Application updates are
> verified with a separate updater key, but that does not remove operating-system
> trust warnings. Only load setup files from servers you trust.

## How It Works

The app consumes a strict declarative manifest describing the Minecraft version,
loader, resources, launcher profile, and multiplayer entry. It never accepts
scripts or shell commands from a server.

1. Enter the server's Minecraft address and your code. New players type the
   invitation code they were sent. Returning players type the setup code if
   Minecraft showed one. Leave the field empty if you have no code.
2. Choose a launcher or **Manual setup**, then an approved profile. The app
   selects a launcher for you only if it finds just one.
3. Review the steps and press **Set up**, or **Continue** if the setup is already
   up to date. For a read-only manual check, browse to a game folder or type its
   path.
4. Setup checks itself, sends the code if there is one and says what to do next.
   If the server does not accept the code, or you are new and sent none, enter
   it on the same screen. Minecraft asks for an invitation code again when you join.
5. Reopen the app later to update or send a new code. The last server is filled
   in, and the app goes straight to the steps with the last launcher and profile.

Each automated setup uses a separate managed game directory. The app remembers the
exact manifest the player approved and will not silently apply a newer one.

Open the Minecraft Launcher or SKlauncher 3.2 once, then close it before setup.
You can skip running the server's Minecraft version first. If its version file
is missing, the manager downloads it from Mojang. Select the new profile and
press **Play** to let the launcher download the game, libraries and assets.

## Download

Development installers for Apple Silicon and Intel macOS, Windows, and Linux are
available on the [GitHub Releases page](https://github.com/lutzseverino/minecraft-setup-manager/releases).
See [supported launchers and manual checks](docs/usage/reference/supported-capabilities.md).

[Verify the download](docs/usage/reference/application-updates.md#release-contract)
before installing. Do not bypass a security warning for a file obtained outside
the official releases.

Updater-enabled desktop builds check for a newer application version in the
background. They do not download or install it until you review the version and
choose **Update and restart**. If you use `v0.1.3` or `v0.1.4`, plan to install
the first release on the [new update channel](docs/usage/reference/application-updates.md#bootstrap-state)
manually.

## Server Contract

For `play.example.com`, the app requests the approved profile index first.
Only HTTP 404 leads to a request for `manifest.json` in the same directory.

```text
https://play.example.com/.well-known/minecraft-setup-manager/profiles.json
```

The language-neutral schema, semantics, fingerprints, publication rules, and
optional setup attestation are owned by the
[Minecraft Setup Protocol](../protocol/README.md).
Server-specific manifests belong in server-owned infrastructure, not this app.

## Development

From `manager/`, use the [shared setup and validation](../docs/development/README.md),
then run `npm run tauri:dev` for the desktop app or `npm run dev` for browser mode.
Application settings live in [`src-tauri/tauri.conf.json`](src-tauri/tauri.conf.json).

See [run the manager locally](docs/development/how-to/run-locally.md) for browser mode and
verification. `npm run check` is the canonical frontend and tooling gate. CI
also checks Rust formatting, tests, strict Clippy, and native bundles across the
supported operating systems.

## Documentation

Start with the [documentation index](docs/README.md). Documentation is organized
by reader intent so durable guidance has one predictable home.

## License

Minecraft Setup Manager is available under the [MIT License](LICENSE).

## Shared development

Run component commands from `manager/`. Follow the
[shared setup and validation](../docs/development/README.md) and
[contribution guide](../CONTRIBUTING.md). Future releases use `manager-v…` tags in
[Minecraft Setup](https://github.com/lutzseverino/minecraft-setup/releases).
