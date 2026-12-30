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
AuthMe's LoginEvent and v3 API. It registers no Paper login or join handlers
in this mode.

Join, then authenticate. Only after AuthMe confirms this connection does
the gate check bypass and compliance. Missing confirmation logs a warning
and issues no code. Verify that the next authenticated login succeeds after
redemption.

The default failure policy allows login during storage outages. Choose
`deny` only if the resulting lockout risk is acceptable.
