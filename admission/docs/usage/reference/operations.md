# Operator reference

These rules govern membership, invitation management and server records.

## Commands and permissions

The console can run every command. Players must sign in with AuthMe.
Both permission nodes default to false, including for operators.

- `minecraftadmission.invitation.issue` allows creation and access to your own invitations.
- `minecraftadmission.invitation.manage` includes those commands for all invitations,
  plus the member list, revocation and recovery.

| Command | Permission | Result |
| --- | --- | --- |
| `/invite create <player>` | issue | Issue a seven-day, single-use invitation. |
| `/invite cancel <player>` | issue | Cancel a live invitation. |
| `/invite list` | issue | Show visible pending invitations and, for managers, members. |
| `/invite revoke <player>` | manage | End membership, cancel recoveries and disconnect the player. |
| `/invite recover <player> <new>` | manage | Invite the new name to take over the old membership. |

Use the exact name the player will join with for `create` and the new name in
`recover`. Offline UUIDs depend on case. Names must have 3–16 ASCII letters,
digits or underscores.

`cancel`, `revoke` and `recover` find existing names regardless of case.
Replies show the stored spelling, including when a member or pending invitation
blocks a duplicate. If the capitals are wrong, cancel the pending invitation
and issue a new one with the correct name.

Click the chat message to copy a code without displaying it. The console
prints the code directly. Share privately. If lost, cancel and reissue.

With the [setup publisher](../../../../publisher/docs/usage/how-to/configure-login-gate.md#invitation-codes)
installed, tell the player to start with Setup Manager. It asks for this same
code to report the setup before the first join. That admits nobody and leaves
the invitation pending, so the player types the code again in the game. An
expired, cancelled or used code no longer works there either.

Recovery moves **only membership**, preserving the original inviter and start
date. The old name remains a member until the new name accepts and signs in.
Then Admission disconnects the old name. Transfer passwords, permissions,
inventory and other player data separately. Cancellation or expiry leaves
the old membership intact.

## AuthMe accounts

If a player registers but leaves or is refused before becoming a member,
Admission deletes the new account. With a live invitation they can reconnect,
enter the code and register again. Admission never deletes an existing account.

Keep AuthMe's `settings.registration.forceKickAfterRegister` at `false`, its
default. Otherwise AuthMe disconnects new players before they become members,
and each new account is deleted.

Set AuthMe's `DataSource.caching` to `false`. With the cache on, AuthMe can miss
an account it has just saved. It then tells a new player they aren't registered
and doesn't sign them in.

A server stop between registration and login or a cleanup warning can leave
an account behind. Confirm it was an unfinished registration before running
`authme unregister <name>` in the console.

## Messages

Under `plugins/MinecraftAdmission/`, `config.yml` has one setting,
`messages.catalog`. Its default is `messages.json`, created in English on first
start. Replace it with a shared catalog inside this directory and restart.
Use the [bundled catalog](../../../src/main/resources/messages.json) for the
required keys and placeholders in every locale. In `invite.required`,
`{player}` is the exact name the player tried to join with. Extra messages are ignored.
Dates use the server time zone.

## Records, backups and failure

Back up `admission.json` in the same directory with the server stopped.
Restore it before starting Paper. It holds memberships, invitation digests
and the complete UTC audit history. A missing file starts an empty roster.
Admission leaves damaged, unreadable or newer records untouched. A failed
save leaves the prior state in effect.

If startup fails, Admission refuses everyone, including members, whitelisted
players and operators. Check the MinecraftAdmission error in the console.
Stop the server, fix the problem or restore the file from backup, then restart.

If AuthMe stops while the server is running, Admission refuses everyone and
disconnects players who haven't signed in. Those already signed in stay.
Restart the server to run AuthMe again.

Keep the vanilla whitelist on and empty. Admission enables it and records
each removal before clearing it at startup. Manual entries are removed at
the next start. If startup fails before the audit is saved, the server log
lists the removed players instead. If Paper cannot load the plugin
at all, the empty whitelist keeps players out but vanilla operators can still
join.
