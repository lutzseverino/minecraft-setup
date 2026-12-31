# Application Updates

This reference is authoritative for the application update contract, supported
installer targets, runtime lifecycle, and trust guarantees.

## Release Contract

Server setup instructions can cite the repository, release tag, application
version, installer filename, GitHub SHA-256 digest and update channel. Take the
actual values and digests for each release from
[native acceptance](https://github.com/lutzseverino/homelab/issues/351).
This adds no new metadata format.

As of 2026-12-30, the only manager releases are `v0.1.3` (version `0.1.3`) and
`v0.1.4` (version `0.1.4`). Both are prereleases in
[lutzseverino/minecraft-setup-manager](https://github.com/lutzseverino/minecraft-setup-manager/releases).
Future releases use
`manager-v<version>` in
[lutzseverino/minecraft-setup](https://github.com/lutzseverino/minecraft-setup/releases).

Installer names follow `Minecraft.Setup.Manager_<version>_<suffix>`.

| Platform | Manifest key | Suffix | Installer for `v0.1.4` |
| --- | --- | --- | --- |
| macOS Apple Silicon | `darwin-aarch64-app` | `aarch64.dmg` | `Minecraft.Setup.Manager_0.1.4_aarch64.dmg` |
| macOS Intel | `darwin-x86_64-app` | `x64.dmg` | `Minecraft.Setup.Manager_0.1.4_x64.dmg` |
| Windows NSIS | `windows-x86_64-nsis` | `x64-setup.exe` | `Minecraft.Setup.Manager_0.1.4_x64-setup.exe` |
| Linux AppImage | `linux-x86_64-appimage` | `amd64.AppImage` | `Minecraft.Setup.Manager_0.1.4_amd64.AppImage` |
| Linux Debian | `linux-x86_64-deb` | `amd64.deb` | `Minecraft.Setup.Manager_0.1.4_amd64.deb` |

For `v0.1.4`, detached `.sig` files accompany the EXE, AppImage, DEB and both
macOS updater archives, `Minecraft.Setup.Manager_0.1.4_aarch64.app.tar.gz` and
`Minecraft.Setup.Manager_0.1.4_x64.app.tar.gz`. The DMGs have no `.sig` files.

Before installing, compare the SHA-256 digest GitHub shows for that exact
release asset with the output of `sha256sum FILE` (Linux), `shasum -a 256 FILE`
(macOS) or `Get-FileHash FILE -Algorithm SHA256` (PowerShell). Stop if they differ.

The workflow promotes the Tauri `latest.json` release asset to the channel
after validating the draft and publishing the release. The manifest requires
the numeric application version, HTTPS release-asset URLs and inline signatures
for all five installer-aware keys above. Generic fallback keys are optional.

## Bootstrap State

`v0.1.3` has no embedded updater key, `.sig` files or `latest.json`. It cannot
update itself. `v0.1.4` is the first updater-enabled release and reads
[the old channel](https://raw.githubusercontent.com/lutzseverino/minecraft-setup-manager/update-channel/latest.json).
There is [no bridge](../../../../docs/development/component-releases.md#artifact-and-update-boundaries).
`v0.1.4` cannot discover a release published only on the new channel. Install
it manually unless the owner separately publishes it to the old channel.

- **Source prepared.** The current release configuration points to
  [the new channel](https://raw.githubusercontent.com/lutzseverino/minecraft-setup/update-channel/latest.json).
  This repository has no manager release yet and the channel returns HTTP 404.
- **Published integrity verified.** The old channel serves the exact `v0.1.4`
  `latest.json` asset with version `0.1.4` and the same five signatures. All five
  verify against the public key in
  [tauri.release.conf.json](../../../src-tauri/tauri.release.conf.json).
  Changing one byte fails verification.
- **Private key.** Who holds it and whether it can be recovered remain unproven.
- **Native updating.** A real release-to-release update remains unproven.
  Start with an updater-enabled release that reads the channel under test.
  Passing Linux CI proves neither a real update nor Windows or macOS operation.

## Configuration Boundaries

- `src-tauri/tauri.conf.json` is the ordinary development and CI configuration.
  Builds such as `npm run tauri:dev` start without the native updater plugin.
  They create no updater artifacts and require no signing secret.
- `src-tauri/tauri.release.conf.json` is merged only into tagged release builds.
  Its `plugins.updater` configuration enables the native plugin at startup.
  The release build creates updater artifacts, embeds the public key and
  channel URL, and uses passive Windows installation.
- `src-tauri/capabilities/default.json` permits update check,
  download-and-install, and application restart only.
- `src/lib/tauri.ts` is the sole frontend owner of Tauri guest APIs and retains
  the opaque native update resource.
- `src/hooks/use-app-updater.ts` owns asynchronous lifecycle state. The root app
  coordinates its mutation window with the Minecraft setup workflow.

## Runtime Lifecycle

Updater-enabled release builds check in the background at startup. Development,
browser, and ordinary unsigned production builds do not check; the release
workflow enables the frontend together with the signed runtime configuration.
No available update is treated as a normal result. A failed check shows one line
with **Check again** and does not block setup. Only an update the player started
opens a panel when it fails.

An available update displays current and proposed versions, plain-text release
notes, the trust boundary, and a deferrable consent action. Download and install
begin only after explicit consent. Progress is reported when the server provides
a content length. After Tauri verifies and installs the artifact, the app asks
the process plugin to relaunch. A failed relaunch leaves a visible **Restart
now** action.

The app update action is disabled while setup installation or validation is
mutating Minecraft files. Setup installation is disabled while an app update is
downloading, installing, or restarting.

## Trust Guarantees

Tauri updater signature verification is mandatory. The embedded public key
authenticates that a downloaded update was signed by the corresponding private
key. The application does not enable downgrades.

These guarantees and the required inline signature format come from the
official [Tauri updater documentation](https://v2.tauri.app/plugin/updater/).

The channel manifest is delivered over GitHub HTTPS but is not separately
signed. The channel is therefore trusted to select an artifact and state its
version. A manifest or hosting compromise can hide an update, misrepresent its
metadata, or select any artifact already signed by the updater key. It cannot
modify one of those artifacts or introduce new bytes without a valid updater
signature. Tauri's normal version comparison protects the honest publication
path; it does not make unsigned manifest metadata authentic.

Operating-system trust is separate from updater signing.

- macOS builds are currently ad-hoc signed, not Developer ID signed or notarized.
- Windows builds are currently not Authenticode signed and may trigger
  SmartScreen.
- Linux DEB updates can request operating-system authorization; AppImage updates
  replace the user-owned AppImage.

The first installer and any manual bootstrap can therefore still produce an
operating-system trust warning even though subsequent in-app artifacts are
verified by the updater key.

See Tauri's separate [macOS signing](https://v2.tauri.app/distribute/sign/macos/)
and [Windows signing](https://v2.tauri.app/distribute/sign/windows/) guidance for
the remaining publisher-trust work.
