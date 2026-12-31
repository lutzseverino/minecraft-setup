# Safety Model

## Purpose

Explain the trust boundary around server manifests, downloaded resources, and
local file changes.

## Overview

Minecraft mods run inside Minecraft and should be treated as software. A valid
hash proves that a downloaded file matches what the server requested; it does
not prove that the file is harmless. Players still review the exact requested
setup before applying it.

The installer limits each file to 512 MiB and each run to 2 GiB. It validates
paths and symlinks, downloads into temporary files, checks content hashes, and
uses atomic replacement where the target format permits it.

Application updates use a separate trust boundary. Tauri verifies every update
artifact with the public updater key embedded in the installed app. This proves
the artifact was signed by the holder of the updater private key; it does not
provide Apple notarization, Windows publisher identity, or a malware review.

## Key Concepts

- Automated setup uses an isolated, app-managed game directory per server.
- Manual checks read only the chosen profile’s files and list unmanaged files
  directly in its target folders. They grant no ownership, write no receipt
  and record no installation. They do not verify the installed game or loader.
- Only a missing index (HTTP 404) permits legacy discovery. The manager checks
  every linked document before offering any profile and rejects mixed server IDs.
- Both setup routes repeat validation before sending a setup code. Neither
  the route nor the local path or file list is sent to the server.
- Existing files are replaced or removed only when the app can prove ownership
  of the recorded version.
- User-modified and unowned files are preserved.
- The approved manifest fingerprint is checked again before apply and setup-code
  redemption.
- Public hostnames are resolved once, rejected if any result is non-public, and
  pinned into the network client for the request.
- Server setup attestation is a workflow signal, not anti-cheat or continuous
  proof of local files.
- Application update checks do not mutate local state. Download and installation
  require explicit consent and cannot overlap setup installation or validation.
- The update channel is a mutable discovery pointer, but versioned installers
  and signatures remain on their tagged release. Normal version comparison
  protects the honest publication path.

## Implications

A failed automated setup restores the previous setup. After a crash, the game
can see a mix of old and new files until you open the manager again. Open it
before playing. If recovery cannot finish, the manager opens with a warning.
Close Minecraft and the launcher, free some disk space and open the manager
again. Recovery retries offline. Manual folder checks and manual setup codes
remain available while recovery is blocked.

The manager keeps the old files until the new setup passes its checks and
the installed record is saved. Recovery restores a missing file or replaces
one that still matches what setup wrote. It removes newly added files only
when their hashes still match. It leaves later edits alone, including changes
to `servers.dat`. In the launcher it undoes only its own unchanged fields and
removes a new entry if it is empty or contains only the launcher's `lastUsed`
timestamp. Other profiles, launcher settings and added fields such as Java
arguments survive. The usual `.bak` copies remain available separately.

Setup syncs file contents and, on Unix, the folders affected by renames.
Windows has no equivalent folder sync in the Rust standard library, so a
power loss can defeat that ordering guarantee. If a filesystem refuses a
direct replacement, setup now fails safely. It gives up the retry that moved
the only copy aside before installing its replacement.

The updater manifest itself is not separately signed. Compromise of its hosting
can suppress updates, misrepresent version metadata, or select any previously
signed artifact, but cannot alter an artifact or sign new bytes without the
updater private key. Private-key loss is an availability risk: rotation requires
a transition release signed by the old key.
