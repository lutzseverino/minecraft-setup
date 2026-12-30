# Operator reference

These rules govern membership, invitation management and server records.

## Commands and permissions

The console can run every command. Players must sign in with AuthMe.
Both permission nodes default to false, including for operators.

- `maresmemc.invitation.issue` allows creation and access to your own invitations.
- `maresmemc.invitation.manage` includes those commands for all invitations,
  plus the member list, revocation and recovery.

| Command | Permission | Result |
| --- | --- | --- |
| `/invite create <player>` | issue | Issue a seven-day, single-use invitation. |
| `/invite cancel <player>` | issue | Cancel a live invitation. |
| `/invite list` | issue | Show visible pending invitations and, for managers, members. |
| `/invite revoke <player>` | manage | End membership, cancel recoveries, remove the whitelist entry and disconnect the player. |
| `/invite recover <player> <new>` | manage | Invite the new name to take over the old membership. |

Use the exact case of the player's name. Offline UUIDs depend on case. Names
must have 3–16 ASCII letters, digits or underscores. Case variants of a member
or pending invitation cannot receive another invitation.

Click the chat message to copy a code without displaying it. The console
prints the code directly. Share privately. If lost, cancel and reissue.

Recovery moves **only membership**, preserving the original inviter and start
date. The old name remains a member until the new name accepts and signs in.
Then Admission disconnects the old name. Transfer passwords, permissions,
inventory and other player data separately. Cancellation or expiry leaves
the old membership intact.

## Messages

Under `plugins/MinecraftAdmission/`, `config.yml` has one setting,
`messages.catalog`. Its default is `messages.json`, created in English on first
start. Replace it with a shared catalog inside this directory and restart.
Use the [bundled catalog](../../../src/main/resources/messages.json) for the
required keys and placeholders in every locale. Extra messages are ignored.
Dates use the server time zone.

## Records, backups and failure

Back up `admission.json` in the same directory with the server stopped.
Restore it before starting Paper. It holds memberships, invitation digests
and the complete UTC audit history. A missing file starts an empty roster.
Malformed, unreadable or newer records stop the plugin without replacement.
A failed save leaves the prior state in effect.

Admission turns on the vanilla whitelist before startup checks and reconciles
it with members on startup. It records removals and updates the mirror as
members join or leave. Keep the whitelist enabled. If the plugin fails or
is missing, Paper uses its last whitelist and vanilla operator rules.
Pending invitations cannot grant access. Check the startup error and the
whitelist before reopening the server, especially if startup failed before
the first reconciliation.
