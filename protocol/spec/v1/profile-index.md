# Approved profile index V1

Protocol 1.2.0 adds an optional document. It changes neither the v1 manifest
nor the attestation message schemas.

## Discovery

For address discovery, an index-aware client MAY first request
`GET /.well-known/minecraft-setup-manager/profiles.json` on the same HTTPS
origin used for [manifest discovery](http.md). Ignore the Minecraft port.
If absent (HTTP 404), use the existing `manifest.json` discovery path.
A direct manifest URL still selects that document. Single-manifest peers
continue to work without probing for or publishing an index.

Apply the v1 [HTTP rules](http.md) to the index and each linked manifest,
including public destinations, bounded same-origin redirects, 1 MiB per
document, JSON media type and revalidation. A 304 requires matching cached
content. Check resolved addresses and redirect targets before connecting.
On other errors, unsafe URLs, invalid data or missing or mismatched linked
content, clients MUST fail closed. They MUST NOT silently downgrade to a
single manifest, substitute a different profile or combine generations.

## Document and publication

The index MUST satisfy [the schema](../../schema/v1/profile-index.schema.json).
Reject duplicate object keys, nulls and non-NFC strings as for manifests.
`schemaVersion` is 1. The `profiles` array lists one to sixteen approvals in
presentation order, first by default for a new selection. Each entry binds

- a unique, case-sensitive v1 `profileId`,
- a distinct absolute `manifestUrl` on the index origin (same scheme, host
  and effective port), without user information or fragment, and
- the exact `manifestFingerprint` of that complete
  [normalized v1 manifest](canonicalization.md).

Use immutable URLs, for example a versioned path as in
[the initial index](../../fixtures/approved-profiles/g1.json). A publisher
MUST never replace the bytes at such a URL or point an entry at either
mutable discovery path. A changed document needs a new URL. Publish all
validated immutable documents before atomically switching to a complete
index. Revalidate the index as a unit using its own representation validator.
When also offering legacy discovery, serve a complete approved manifest at
`manifest.json` so its profile and fingerprint can use the same endpoint.

Each linked document MUST pass v1 schema and [semantic validation](manifest.md)
and contain exactly one profile, whose ID matches the entry. Publishers
MUST verify every binding before activation. Clients MUST validate the index
and verify any manifest they use against its entry before saving, previewing,
applying or attesting. Recompute the fingerprint over the entire document.
Never hash an index, filtered projection or display revision as a substitute.
An ordinary single manifest can still contain several profiles sharing one
fingerprint.

Include the mandatory baseline in every profile that requires it. On a
baseline change publish new manifests for **all** containing profiles in one
generation. On an extras-only change keep unaffected manifests, including
their revisions, URLs and fingerprints, unchanged. See the
[generation catalog](../../fixtures/approved-profiles/catalog.json).

## Validation before attesting

Manual and managed setups MUST both satisfy all selected resources, including
those marked `required: false`. This flag changes presentation only. Verify
the file at each exact `target/fileName` and check its bytes against the
authoritative SHA-512 for Modrinth and all declared hashes under the v1
resource rules. A matching file elsewhere cannot satisfy a missing resource.
Unmanaged extras do not count and grant no ownership. Only after successful
validation may either route submit the same [attestation](attestation.md).
