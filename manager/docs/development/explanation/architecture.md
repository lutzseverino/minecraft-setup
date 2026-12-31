# Architecture

## Purpose

Define the manager's ownership boundaries, dependency direction, and current
implementation model.

## Overview

Minecraft Setup Manager is a Tauri 2 desktop app with a Vite, React, and
TypeScript frontend.

The language-neutral manifest contract lives in the sibling `protocol/` tree. Rust manifest models and validators are consumer implementations of
that contract, not its owner. Protocol fixtures run directly in the Rust test
suite and golden fingerprints must match before a protocol update is accepted.

## Key Concepts

### Responsibility Boundaries

- `src/hooks/` owns wizard orchestration, async command state, and lifecycle resets.
- `src/hooks/use-app-updater.ts` owns the independent application-update
  lifecycle; `App.tsx` only coordinates its mutation window with setup work.
- `src/screens/` owns presentational wizard composition.
- `src/components/ui/` owns foundational shadcn/Radix-style primitives.
- `src/components/app/` owns composed app UI pieces.
- `src/config/` owns generic setup UI metadata, such as launcher display details
  and local icon choices. Setup profiles and resource membership come from the
  server manifest.
- `src/lib/types.ts` defines frontend command contracts.
- `src/lib/tauri.ts` is the only frontend module that imports Tauri APIs.
- `src-tauri/capabilities/` grants the webview only the native updater and
  restart operations required by the root update UI.
- `src-tauri/src/commands/` owns thin Tauri command handlers and shared DTOs.
- `src-tauri/src/setup/` coordinates staging, commit and offline recovery.
- `src-tauri/src/app_state/` owns saved servers and durable update state.
- `src-tauri/src/server/` owns server address normalization, manifest discovery,
  and the optional setup-attestation exchange.
- `src-tauri/src/manifest/` owns approved index and manifest fetching, validation, and
  fingerprinting.
- `src-tauri/src/launcher/` owns launcher adapter boundaries.
  `minecraft_profiles.rs` owns the shared `launcher_profiles.json` storage used
  by the official launcher and compatible SKlauncher versions.
- `src-tauri/src/minecraft/` owns local install preparation, Fabric, Modrinth,
  server entry, file repair, and validation modules.
- `src-tauri/src/system/` owns platform path helpers and the problem codes that
  commands return.

Manifest data crosses a strict validation boundary before it can be saved,
planned, or applied. Validation owns schema support, IDs, limits, relationships,
hash and URL policy, and portable path names. Filesystem owners repeat path and
symlink checks before mutation as defense in depth.

Every protocol resource declares one explicit destination filename. Destination
ownership is unique within each manifest using a case-folded comparison. Modrinth remains
a resolution adapter, but its selected primary file must match that declared
destination.

The manager validates the entire index before caching any member. One saved
server holds the ordered approvals and one cached document per index position.
Single manifests use the original cache and state fields. Preview, apply,
validation and redemption select the cached document by profile and verify its
server identity and fingerprint against the saved approval and UI request. App state and cached manifests use serialized,
atomic writes so a crash cannot truncate the only durable copy.

### Dependency Direction

React screens call typed functions from `src/lib/tauri.ts`. They do not import
`@tauri-apps/api` directly or construct managed paths and launcher profiles.

The same boundary wraps Tauri plugin guest APIs. React receives plain update
metadata and normalized progress while `src/lib/tauri.ts` retains the opaque
native updater resource. The release-only Tauri configuration embeds the update
channel and public key without requiring signing secrets during ordinary CI.

Server-specific facts come from setup manifests. The frontend may display resolved
manifest data, but it must not carry server-specific catalogs.

Tauri commands run off the window thread so the wizard can repaint while setup
works. Disk-only commands use `#[tauri::command(async)]`. Commands that
can reach `reqwest::blocking` use `commands/network.rs` to run the whole operation
on Tauri's blocking pool. Calling that client directly in an async task can panic.
The folder picker uses an async command. Installer behavior belongs below
these handlers, behind service modules or launcher adapters.

Launcher adapters may inspect or update launcher-specific profile data. They
must not resolve Modrinth projects, choose Fabric files, or make manifest policy
decisions.

Minecraft modules may resolve downloads, hashes, Fabric installation,
`servers.dat`, and validation. They should not own launcher-specific profile
mutation.

Each saved server owns a namespaced instance root derived from its stable server
ID. Manifest folder names are display leaves inside that root, never global
instance identifiers. A resource destination may be replaced only when the
planner supplies the previous managed file and its current hash still matches.

### Current Implementation State

The app currently resolves and stores server manifests, consumes manifest-defined
setup profiles, builds setup plans from saved manifests, prepares Minecraft and
Fabric version files, creates the isolated game folder, syncs hash-pinned direct
resources and pinned Modrinth files, writes a setup receipt, creates or updates
the optional `servers.dat` entry and an official Minecraft Launcher or stable
SKlauncher 3.2 profile, validates those local files and launcher settings, and
exports a small report.
Manual setup saves the profile preference before the folder check, leaving
installed state and file ownership unchanged. A Rust
command uses `tauri-plugin-dialog` to return a chosen path. The webview gets
no dialog plugin permissions. `minecraft/manual.rs` reads the folder and
compares observed paths and digests against the selected resources.

When the player enters a setup or invitation code, the backend repeats local
validation and redeems that code against the approved manifest origin. React
never submits an attestation directly. The server answers both kinds with the
same problem codes, so for an invitation code the frontend prefers
`errors.<code>_invitation`.

Failed commands return a message and, for problems a player is likely to meet,
a stable code. Backend functions keep plain string errors: `system/problem.rs`
carries the code inside the string, so added context does not lose it, and
separates it at the command boundary. The frontend translates `errors.<code>`.
Any other problem shows a translated general sentence followed by the message.
To explain a new problem, add its code in `problem.rs` and its text in every
language.

One press on the steps screen applies the setup, validates it and redeems the
code. The final screen can redeem another code without applying setup again. It
also offers the code box after a first setup that sent no code.

Updater-enabled release builds also perform a non-blocking application update
check.
The player must consent before download and install. App update installation and
Minecraft setup mutation are mutually excluded, and the app relaunches only
after Tauri has verified and installed the signed artifact.

An automated run holds an exclusive file lock in app data. Other windows can
open, but cannot apply, validate, undo or overwrite state during that run.
Saved server reads share a mutex with state writes, including the final rename,
so they can run during downloads.
Startup skips recovery when the lock is busy and shows a warning if recovery
fails. Automated preview, apply, validation and setup-code redemption retry
recovery before using the plan.

Before staging, setup checks for the launcher's `launcher_profiles.json`.
It reuses an existing `versions/<id>/<id>.json`. If missing, setup looks up
the exact ID in [Mojang's version list](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json),
downloads the listed JSON and verifies its SHA-1 before writing it atomically.
An unknown ID or failed download stops setup before Fabric or other files
change. A failed Mojang download has its own problem code, so the player reads
that Mojang could not be reached, not the Minecraft server, and is asked to
check the connection and retry.
The launcher downloads the game, libraries and assets on **Play**.

Setup resolves each selected resource once. It checks ownership, stages verified
downloads, the receipt and the merged server list in `instances/<hash>.setup`
beside the server instance, then checks ownership again. The launcher and
installed-state files are prepared beside their respective targets. Minecraft
and Fabric version files remain available for reuse after an interruption.

Before the first swap, `state.json` records the server's pending file changes,
hashes and launcher entry. Setup moves each old file into staging
and checks its hash again to catch edits made during the ownership check.
It renames new files into place and updates the launcher. Local checks reuse
the resolved resources without contacting Modrinth again. A single rename publishes the
installed record and clears `pending`. Only cleanup remains after that commit.

Errors before commit and crashes with a pending record use the same
[offline recovery](safety-model.md#implications). Until recovery runs, Minecraft
can see a mix of files. Unix syncs the affected directories after renames.
Windows lacks a folder sync in the Rust standard library.

Relocated SKlauncher workspaces, SKlauncher 4.0, and manual profile writes remain
launcher-adapter work. Manifest trust pinning remains a manifest/app-state
concern.

## Implications

- New side effects belong in the Rust module that owns the affected domain.
- Frontend code depends on typed command contracts rather than backend details.
- Protocol changes are reviewed in the shared sibling tree and its
  conformance fixtures.
- Unsupported launcher behavior remains disabled until its adapter can apply
  and validate the complete operation.
