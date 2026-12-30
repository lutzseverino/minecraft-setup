# Commands And Permissions

## Command

`/setuppublisher` requires `minecraftsetup.admin`. Each command lists every profile ID and fingerprint.

| Subcommand | Behavior |
| --- | --- |
| `status` | Shows active approvals, gate mode and HTTP state |
| `validate` | Checks all configured sources without activating them |
| `publish` | Validates, publishes and activates the whole set |
| `reload` | Reloads configuration, approvals, messages and listeners. Clears pending codes on success. A failed reload keeps the previous setup running. |

## Permissions

| Permission | Default | Behavior |
| --- | --- | --- |
| `minecraftsetup.admin` | Operators | Uses administration commands |
| `minecraftsetup.bypass` | Operators | Bypasses gating while granted |
