# Protocol changes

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
