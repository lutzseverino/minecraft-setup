# Supported Capabilities

This page records the setup actions the manager can complete and
validate.

| Capability | Status | Notes |
| --- | --- | --- |
| Official Minecraft Launcher | Supported | Creates and validates an isolated launcher profile |
| Vanilla Minecraft | Supported | Uses a pinned Minecraft version |
| Fabric | Supported | Installs a pinned loader profile from Fabric Meta |
| Modrinth resources | Supported | Pins project and version metadata and verifies the file |
| Direct resources | Supported | Requires public HTTPS and a SHA-256 or SHA-512 hash |
| Multiplayer server entry | Supported | Preserves unrelated entries in `servers.dat` |
| Setup updates | Supported | Previews additions, changes, and safe removals before applying them |
| Application updates | Prepared | [Updater artifacts](application-updates.md#bootstrap-state) published with the selected key. Native updating remains unproven. |
| Setup and invitation codes | Supported | Checks in with the server only after local validation passes |
| SKlauncher 3.2 | Supported | Requires a live standard workspace marker; see [launcher evidence](launcher-validation.md) |
| Relocated SKlauncher and SKlauncher 4.0 | Unsupported | Disabled until their workspace or instance contracts can be discovered safely |
| Approved profiles | Supported | Select or switch profiles within one saved server |
| Manual setup | Check only | Select or type a game folder and check every selected resource without installing |
| Languages | English, Spanish, Catalan | Browser prefixes `ca` and `val` select Catalan. English is the fallback. |
| Signed manifests | Planned | Trust currently comes from the server address and the player's review |

The backend rejects unsupported plan actions. A partial install cannot be
reported as complete.
