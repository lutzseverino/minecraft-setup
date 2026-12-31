# Protocol changes

## 1.4.0

This release lets new players report their setup with an invitation code before they first join. It is also the first published release to include 1.3.0 and 1.2.0 below, which were never released separately.

If you are updating from 1.1.1:

- Your manifests, fingerprints, `schemaVersion` and `protocolVersion` stay the same.
- Check direct download addresses against the [public address rules](https://github.com/lutzseverino/minecraft-setup/blob/protocol-v1.4.0/protocol/spec/v1/public-addresses.md). Some addresses that passed before are now rejected.
- If your server enforces setup, refuse logins when the check fails. Version 1.1.1 recommended letting players in.
- Profile lists and invitation codes are optional. A server that follows an older version rejects invitation codes, so update servers before clients start sending them.
- When you pin this version, also include `schema/v1/attestation-request.schema.json`, `spec/v1/public-addresses.md` and `fixtures/approved-profiles/invitations.json`, which the list under 1.2.0 doesn't name.

The protocol itself requires no particular Minecraft, Java or AuthMe version. Setup Publisher 0.2.0 supports this version, and so will Setup Manager 0.2.0.

- A server MAY accept an [invitation code](https://github.com/lutzseverino/minecraft-setup/blob/protocol-v1.4.0/protocol/spec/v1/attestation.md#invitation-codes)
  as the attestation `challenge`, so a new player can report setup before
  joining. The request schema now also allows 20 symbols. The rules for issued
  16-symbol challenges, `protocolVersion` and all existing fixtures are
  unchanged. [New examples](https://github.com/lutzseverino/minecraft-setup/blob/protocol-v1.4.0/protocol/fixtures/approved-profiles/invitations.json)
  cover redemption.
- An enforcing server SHOULD now [refuse logins](https://github.com/lutzseverino/minecraft-setup/blob/protocol-v1.4.0/protocol/spec/v1/attestation.md#login-policy)
  when its check fails. The specification previously recommended admitting
  players. Schemas, fingerprints and the attestation exchange are unchanged.

## 1.3.0

- Defined [public download addresses](spec/v1/public-addresses.md) for
  direct resources and profile discovery. DNS names starting with `fc` or
  `fd` are accepted. A trailing dot no longer bypasses the restrictions
  on `localhost`, its subdomains and `*.local`.
- Reject unparseable URLs, noncanonical IPv4 (including abbreviated,
  integer, hexadecimal, octal, trailing-dot and encoded forms), IPv6 zones
  and multicast. The pinned tables now reject previously missed special
  ranges including shared, benchmarking and documentation space, and
  preserve public exceptions such as `192.0.0.9` and `192.0.0.10`.
  Unlisted IPv6 outside `2000::/3` is rejected. IPv4-mapped addresses
  follow their embedded IPv4 verdict.
- Development mode permits only literal loopback as an exception. Private
  and link-local addresses and `*.local` no longer qualify.
- `schemaVersion` stays 1. RFC 8785 canonicalization, SHA-256 fingerprints
  and all existing fixture expectations are unchanged.

## 1.2.0

- Added optional [approved profile discovery](spec/v1/profile-index.md) and a
  separate [index schema](schema/v1/profile-index.schema.json). Each approved
  choice pins its own complete v1 manifest. Legacy single-manifest discovery,
  validation, canonicalization and the [v1 catalog](fixtures/v1/catalog.json)
  remain unchanged.
- Specified [authenticated issuance and post-kick redemption](spec/v1/attestation.md),
  including opt-in server-side authentication after admission and approval
  checks across publication. Enforcement remains disabled by default.
  Both `schemaVersion` and attestation `protocolVersion` remain 1.
- Added [offline conformance examples](fixtures/approved-profiles/README.md)
  for independent publisher and manager implementations. Adoption and
  deployment are separate from publishing this contract.

### Pinning the contract

Replace `<commit>` with the full 40-hex merged commit ID in each URL.
For the specification, follow relative links at that revision. For raw
artifacts, append each listed path to the same raw base URL.

```text
https://github.com/lutzseverino/minecraft-setup/tree/<commit>/protocol/spec/v1/
https://raw.githubusercontent.com/lutzseverino/minecraft-setup/<commit>/protocol/

package.json
CHANGELOG.md
spec/v1/profile-index.md
spec/v1/attestation.md
schema/v1/profile-index.schema.json
fixtures/approved-profiles/catalog.json
fixtures/approved-profiles/redemptions.json
fixtures/approved-profiles/interleavings.json
fixtures/approved-profiles/files.json
```

Resolve catalog paths and generation filenames beside the pinned catalog.
These URLs identify protocol artifacts. Deployment manifests use immutable
URLs on the deployment's own HTTPS origin.
