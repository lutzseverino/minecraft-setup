# Protocol changes

## Unreleased

- A server MAY accept an [invitation code](spec/v1/attestation.md#invitation-codes)
  as the attestation `challenge`, so a new player can report setup before
  joining. The request schema now also allows 20 symbols. The rules for issued
  16-symbol challenges, `protocolVersion` and all existing fixtures are
  unchanged. [New examples](fixtures/approved-profiles/invitations.json)
  cover redemption.
- An enforcing server SHOULD now [refuse logins](spec/v1/attestation.md#login-policy)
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
