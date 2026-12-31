# Approved profile conformance vectors

Use these offline examples independently of the [original v1 catalog](../v1/catalog.json).
All addresses, digests, player IDs and codes here are test data. Resolve URLs
against the local files only. Do not fetch resources.

1. Validate every manifest in [catalog.json](catalog.json) with v1 and
   reproduce its fingerprint. Each generation's ID names its index
   ([g1](g1.json), [g2](g2.json), [g3](g3.json)). Resolve each exact URL to
   the corresponding local file. Check each catalog record by looking up
   its manifest's fingerprint and testing that pair against the named
   generation. The two shared manifests illustrate why one fingerprint
   cannot isolate an extras-only change.
2. Run [redemptions.json](redemptions.json) with g3. Issue the test challenge
   after authentication, kick, and redeem with no game session. Use only
   `request` as the POST body. `automated` means managed installation.
   `record` omits the implementation's validation timestamp.
3. Run [interleavings.json](interleavings.json) the same way, substituting
   the complete approval set from `issue` for g3 at issuance. Each case
   starts fresh. Begin redemption, then apply any `publishBeforeCommit`
   before committing the request. Evaluate expiry at `elapsedSeconds`
   since issuance (zero if absent). `restart` loses pending authority and
   `storageUnavailable` prevents a safe write. Apply any `publishAfterCommit`
   after saving the record. For success, `compliant` describes whether that
   saved pair still qualifies on reconnect after all publications. For
   failure, verify status, problem code and no change to any saved record.
4. If the server accepts invitation codes, run
   [invitations.json](invitations.json). Each case starts with the invitation
   issued under `issue` (g3 if absent) and nobody signed in. `state` cancels or
   consumes it, or makes it impossible to check, before the request. The other
   fields mean the same as above. The invitation stays pending after every case
   that leaves it live.

The lifetimes and sample codes belong to these tests.
Real challenges require fresh cryptographically secure randomness. See
[attestation](../../spec/v1/attestation.md) and
[profile discovery](../../spec/v1/profile-index.md).

## Local file checks

For [files.json](files.json), start with the listed profile's selected
files at their exact destinations with the listed SHA-512 digests. Apply
any indicated deviation by resource ID. `extraFrom` adds the other profile's
extra files as unmanaged files. `wrongName` appends `.old` and `wrongTarget`
moves a mod to `config`. `wrongSha512` substitutes 128 zero digits.
`accepted` indicates whether this local check permits attestation for
either installation route. No actual game files are needed.
