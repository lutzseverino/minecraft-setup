# Setup compliance

The gate checks a trusted UUID at Paper login or waits for AuthMe to confirm
the connected player after join. It reads bypass on every decision. A saved
record qualifies only while its exact profile and fingerprint remain approved.
Changing one indexed profile leaves the others valid. Profiles in one shared
manifest all change together.

A memory-only code binds the player, expiry and immutable approval set.
Reconnects reuse an unused code only for that player and unchanged set.
A kick leaves the code redeemable. A restart loses it.
While enabled, the plugin replaces displayed codes in Paper logs with
`[REDACTED]`, including codes in disconnect messages.

Publication, issuance and redemption share a lock. Redemption checks expiry
and membership in both the issued and current sets, then consumes the code
and saves the UUID, profile, fingerprint and validation time. Failed storage
restores the reservation. A later publication can make a record stale.

A 20-symbol code is an invitation code. `AdmissionAdapter` asks the admission
plugin by reflection which player it invites. Redemption then uses the same
lock and checks, but only against the current set, and consumes nothing.
The log filter matches setup codes only. Admission prints the first owner's
invitation code in the console, where it must stay readable.

Attestation reports client validation. It cannot prove files remain unchanged
or prevent a modified client from reproducing a request.
