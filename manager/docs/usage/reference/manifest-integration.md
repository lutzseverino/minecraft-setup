# Setup Manifest Integration

Minecraft Setup Manager consumes versioned manifests from the independently
versioned [Minecraft Setup Protocol](../../../../protocol/README.md) tree. The sibling tree
is the source of truth for schema, semantics, canonical fingerprints, fixtures,
and HTTPS publication behavior.

## Discovery

For `play.example.com:25566`, the manager requests
`https://play.example.com/.well-known/minecraft-setup-manager/profiles.json`.
Only HTTP 404 at that step selects `manifest.json` in the same directory.
A direct manifest URL skips the index. The Minecraft port does not affect
HTTPS discovery. Local development can use a direct loopback HTTP URL.

The [protocol 1.2.0 index](../../../../protocol/spec/v1/profile-index.md) binds
one to sixteen ordered profile IDs to distinct same-origin HTTPS manifest URLs
and whole-document fingerprints. Each document must contain just its listed
profile. All must share a manifest ID because that ID and the entered address
identify one saved server. Any failure rejects the entire list. Each check
requests fresh JSON documents of at most 1 MiB each.

Players start with the first profile unless their saved choice is still
approved. After an automated setup, the saved server opens at the steps with the
launcher and profile used last. To switch, choose another profile from the
progress bar.
A single manifest can still offer several profiles with a shared fingerprint.

## Consumer Behavior

The Rust backend parses and validates the complete manifest before saving it.
Unknown fields, explicit nulls, unsafe names, invalid relationships, ambiguous
destinations, unsupported schema versions, and insecure resource URLs fail
closed.

The manager normalizes valid manifests according to protocol v1, serializes the
result with RFC 8785 JSON Canonicalization Scheme, and records a fingerprint in
this form:

```text
msm-v1-sha256:<digest>
```

Plan and apply commands carry the fingerprint shown during review. If the saved
manifest changes, the player must review the new plan before anything is
applied.

Every selected resource has an explicit destination filename. Automated setup
verifies direct resource hashes and resolves pinned Modrinth metadata against
the declared project, version, Minecraft version, loader, primary filename,
size, CDN URL, and SHA-512 digest.

Manual checks require every selected file, including those marked
`required: false`, to match every declared hash at its exact `target/fileName`.
For each Modrinth file found there, the manager also performs the same metadata
checks as automated setup and verifies the file against Modrinth's SHA-512.
Other files directly inside the selected target directories are reported
separately and ignored. Locally installed Minecraft and loader versions are
informational.

With a setup or invitation code the backend repeats validation and sends the same
[attestation](../../../../protocol/spec/v1/attestation.md) for either route,
using the selected profile ID and the fingerprint of its complete manifest.

## Updating The Protocol

Protocol updates are reviewed in the same repository against the shared
`protocol/` tree. Run the full protocol and consumer conformance suites for
changes to schemas, fixtures or semantics. Release the components independently;
the manager's implementation remains distinct from the normative protocol.
