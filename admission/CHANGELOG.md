# Minecraft Admission changes

## 0.1.0

First release of Minecraft Admission, a Paper plugin that makes an offline server invite-only. Invited players enter a single-use code, sign in with AuthMe and become members.

**Needs:**

- Paper with the 1.21.11 dialog and configuration APIs, or newer, with `online-mode=false`.
- The Java version your server requires, at least 21.
- AuthMe 6.
- A permissions plugin such as LuckPerms if players, not just the console, will manage invitations.

The target setup is Paper 26.3, AuthMe 6.0.1 and LuckPerms. Minecraft Setup Publisher is optional. Use version 0.2.0 if players should report their setup before the first join. That also needs Setup Manager 0.2.0, which comes out after this release.

### Before you install

- **Back up `whitelist.json`.** Admission turns the whitelist on and empties it at every start, including names you add by hand.
- **Everyone needs an invitation**, including current players and operators. Existing AuthMe accounts and passwords stay.
- In AuthMe, keep `settings.registration.forceKickAfterRegister` at `false`. Otherwise every new account is deleted.
- In AuthMe, set `DataSource.caching` to `false`. Otherwise new players can be told they aren't registered.
- Put the JAR in `plugins/`, restart, and run `invite create <player>` in the console for the owner. Then follow [install and invite the owner](https://github.com/lutzseverino/minecraft-setup/blob/admission-v0.1.0/admission/docs/usage/how-to/install.md).

### What it does

- **Invitations:** each code works once, for one exact player name, for seven days. Players have two minutes to enter it and can reconnect to try again. Members don't see the code screen again.
- **Commands:** `/invite create`, `cancel` and `list` manage invitations. `/invite revoke` ends a membership and disconnects the player. `/invite recover <player> <new>` moves a membership to a new name, but not passwords, permissions or inventory.
- **Permissions:** `minecraftadmission.invitation.issue` lets a player invite others and manage their own invitations. `minecraftadmission.invitation.manage` covers all invitations and members. Nobody has either by default, not even operators.
- **Private codes:** a player who creates an invitation clicks to copy the code without showing it on screen. The console prints it.
- **Unfinished registrations:** if a new player registers but leaves or is refused before becoming a member, their new AuthMe account is deleted so the name stays free. Existing accounts are never deleted.
- **Your own texts:** edit `messages.json`, or choose another file in the plugin folder with `messages.catalog`. It can hold several languages.
- **Records:** members, invitations and their history are in `plugins/MinecraftAdmission/admission.json`. Back it up with the server stopped.

### If something fails

- If Admission cannot start, nobody can join, not even operators. Check the console, fix the problem and restart.
- If AuthMe stops, nobody can join until you restart. Players already signed in stay.
- If Paper cannot load the plugin at all, the empty whitelist keeps players out, but operators can still join.

The [operator reference](https://github.com/lutzseverino/minecraft-setup/blob/admission-v0.1.0/admission/docs/usage/reference/operations.md) covers commands, records and recovery.
