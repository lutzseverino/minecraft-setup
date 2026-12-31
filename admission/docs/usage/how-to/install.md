# Install and invite the owner

Use the console to admit the first member, even if the owner is an operator.

## Steps

1. Check the [requirements](../../../README.md). Confirm that Paper runs with
   `online-mode=false` and that AuthMe handles registration and passwords.
2. Stop the server and back up `whitelist.json`. Admission records and removes
   all entries at each start. Keep the console private.
3. Put `MinecraftAdmission-<version>.jar` in `plugins/` and start Paper.
4. Run `invite create Alex` in the console, using the owner's exact name.
   Deliver the console code privately. The invitation expires in seven days.
5. If the server runs the setup publisher, type the code in Setup Manager
   first and finish the setup.
6. Connect with that name, submit the code within two minutes, then register
   or sign in with AuthMe. A wrong code or timeout disconnects the client.
   Reconnect to retry a pending invitation.
7. Grant access to manage invitations through your permissions plugin. For
   LuckPerms, run `lp user Alex permission set minecraftadmission.invitation.manage true`
   in the console.

## Verification

Run `invite list` in the console and check that the owner appears as a member.
Check that `whitelist list` is empty. On reconnect the owner should see no
invitation dialog.

## Notes

- Operators need invitations too. Manage access using the
  [invitation commands](../reference/operations.md).
- Codes ignore case, spaces and hyphens. O counts as zero, I and L as one.
  Keep the code dialog and clipboard out of broadcasts.
