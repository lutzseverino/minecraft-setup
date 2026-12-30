# Configure the login gate

1. [Configure the reverse proxy](configure-reverse-proxy.md). Enforcement
   requires both `http.enabled` and `http.trust-forwarded-for` after verifying
   the proxy overwrites the client address header.
2. Use `online-mode=true` for the standard Paper login gate. For an offline
   server, follow the AuthMe steps below before enabling enforcement.
3. Start with `gate.mode: advisory`. Check the chat message, redeem the code
   after validating setup and reconnect. Verify that bypass works only while
   the player holds `minecraftsetup.bypass`.
4. Set `gate.mode: enforce` and run `/setuppublisher reload`. Test with a
   player who needs setup. The disconnect screen should contain a code the
   player can redeem before reconnecting.

## AuthMe

Install and enable AuthMe 6 with `preventOtherCase: true` so account casing
stays consistent. Set `gate.authme: true` and reload. The plugin requires
AuthMe's LoginEvent and v3 API. In this mode setup is checked only after
sign-in, never at Paper login.

Join, then authenticate. Only after AuthMe confirms this connection does
the gate check bypass and compliance. Missing confirmation logs a warning
and issues no code. Verify that the next authenticated login succeeds after
redemption.

## When the plugin fails

With `gate.mode: enforce`, a plugin that cannot start refuses everyone,
operators and bypass holders included. Check the MinecraftSetupPublisher error
in the console, fix the problem and restart. If `config.yml` cannot be read, the
mode is unknown, so the plugin refuses everyone whatever it was.

If the plugin is running but cannot read setup state, for example after a
failed save, it refuses everyone without the bypass permission. Restart after
fixing the storage. `gate.failure-policy` changes neither case.

With `gate.mode: enforce` and `gate.authme: true`, if AuthMe stops while the
server is running, the plugin refuses everyone and disconnects players who
haven't signed in. Those already signed in stay. Restart the server to run
AuthMe again. In `off` and `advisory` mode the server stays open.

Paper runs without the plugin if it cannot load the JAR at all, so check the
console after replacing it.
