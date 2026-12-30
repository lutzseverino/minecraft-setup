# Launcher compatibility

## Minecraft 26.3 with Fabric 0.20.1

No native launcher run has happened for this target. [Issue #80](https://github.com/lutzseverino/minecraft-setup/issues/80)
tracks all six runs. The Rust adapter test available to native CI writes an
isolated launcher profile, reads back `fabric-loader-0.20.1-26.3` and the game
directory, and repeats the write to check idempotence. It uses fixture files
and starts neither launcher nor Minecraft.

| Platform | Launcher | Automated evidence | Native run |
| --- | --- | --- | --- |
| Windows | Official Minecraft Launcher | Rust adapter test | Pending |
| Windows | SKlauncher 3.2.18 | Rust adapter test | Pending |
| macOS | Official Minecraft Launcher | Rust adapter test | Pending |
| macOS | SKlauncher 3.2.18 | Rust adapter test | Pending |
| Linux | Official Minecraft Launcher | Rust adapter test | Pending |
| Linux | SKlauncher 3.2.18 | Rust adapter test | Pending |

## Historical SKlauncher 3.2.18 evidence

The [Linux round trip](../../../validation/sklauncher/evidence/3.2.18-linux.json)
used vanilla Minecraft 1.21.6. The [probe](../../development/how-to/validate-sklauncher.md)
now targets the Fabric version above. SKlauncher 4.0 remains unsupported.

The supported launcher JAR has SHA-256
`25a73e3770a1d8d14bce53e8920e2e893aacc3c715d0fb22f878ef2090d03863`.
Compatibility is based on the
[original validation record](https://github.com/lutzseverino/minecraft-setup-manager/blob/15d9f67de96b844ff76852a045d050e835c2e1ef/validation/sklauncher/evidence/3.2.18-linux.json)
and its
[validation account](https://github.com/lutzseverino/minecraft-setup-manager/blob/15d9f67de96b844ff76852a045d050e835c2e1ef/docs/reference/launcher-validation.md).

The standard workspace accepts the manager's deterministic UUID-compatible
profile key and retains the profile name, game directory, version, type,
creation time and icon. SKlauncher adds its own `lastUsed` value without
changing the profile key, preserves unrelated top-level launcher-profile data,
and may remove unrecognized fields from an individual profile object. The
manager recognizes the retained profile as unchanged without an additional
backup.

Support covers SKlauncher 3.2 with its standard Minecraft workspace. It does not
cover relocated `--workDir` installations, SKlauncher 4.0, or native execution
of the launcher on Windows and macOS.
