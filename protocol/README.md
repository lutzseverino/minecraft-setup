# Minecraft Setup Protocol


Minecraft Setup Protocol defines the declarative document a server publishes to
describe its desired client setup. It is independently owned so a desktop app,
Paper plugin, static generator, or another implementation can conform without
depending on another product's internal models.

The protocol never carries commands or scripts. A manifest may describe a
Minecraft version, loader, setup profiles, managed resources, launcher display
names, and a multiplayer server entry. The client remains responsible for how
those requests are reviewed and safely applied.

## Protocol V1

See [1.3.0 changes and immutable consumer links](CHANGELOG.md) and the
[approved profile conformance collection](fixtures/approved-profiles/README.md).

Version 1 is defined by these normative artifacts:

| Artifact | Purpose |
| --- | --- |
| [`schema/v1/profile-index.schema.json`](schema/v1/profile-index.schema.json) | Optional approved profile index |
| [`spec/v1/profile-index.md`](spec/v1/profile-index.md) | Profile discovery, publication and validation |
| [`schema/v1/manifest.schema.json`](schema/v1/manifest.schema.json) | Structural JSON Schema 2020-12 contract |
| [`schema/v1/attestation-request.schema.json`](schema/v1/attestation-request.schema.json) | Setup attestation request contract |
| [`schema/v1/attestation-response.schema.json`](schema/v1/attestation-response.schema.json) | Successful attestation response contract |
| [`schema/v1/problem.schema.json`](schema/v1/problem.schema.json) | Machine-readable protocol error contract |
| [`spec/v1/manifest.md`](spec/v1/manifest.md) | Semantic validation and resource behavior |
| [`spec/v1/canonicalization.md`](spec/v1/canonicalization.md) | Normalization and stable fingerprints |
| [`spec/v1/public-addresses.md`](spec/v1/public-addresses.md) | Public download addresses and development exception |
| [`spec/v1/http.md`](spec/v1/http.md) | Discovery and publication over HTTPS |
| [`spec/v1/attestation.md`](spec/v1/attestation.md) | Optional setup challenge, invitation code and attestation exchange |

The fixtures under [`fixtures/v1`](fixtures/v1) are executable conformance
examples. Their catalog records whether each document is valid, the expected
error code for invalid documents, and golden fingerprints for valid documents.

## Implementations

A conforming producer must validate the final manifest bytes before publishing
them. It should generate immutable, hash-pinned resources rather than resolving
moving versions for every client request.

A conforming consumer must perform both schema and semantic validation before
saving, previewing, or applying a manifest. Accepting a document does not mean a
consumer must support every requested setup action; unsupported work must fail
closed rather than produce a partial successful setup.

The JavaScript modules in [`src`](src) are a reference validator and
canonicalizer for this repository's fixtures. They are not a runtime dependency
or privileged implementation of the protocol.

The optional attestation exchange lets a server ask a player to run the setup
manager before playing. It is a workflow signal, not remote proof that the
player's files remain unchanged. Servers needing a trusted client handshake
must use a separately reviewed client component.

## Documentation

[Documentation index](../docs/README.md)

## Contributing

[Contributing](../CONTRIBUTING.md)

## License

[MIT License](LICENSE)

## Shared development

From `protocol/`, run `npm run check` for lint, tests and fixtures, or
`npm run format` to apply Biome formatting. The versioned JSON schemas in
`schema/` configure the reference validator. Follow the
[shared setup and validation](../docs/development/README.md) and
[contribution guide](../CONTRIBUTING.md). Future releases use `protocol-v…` tags in
[Minecraft Setup](https://github.com/lutzseverino/minecraft-setup/releases).
