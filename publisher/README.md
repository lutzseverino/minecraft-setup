# Minecraft Setup Publisher


Minecraft Setup Publisher is a Paper plugin for servers that use
[Minecraft Setup Manager](../manager/README.md).
It publishes a single setup manifest or an ordered index of approved profiles.
An optional gate checks setup at Paper login or after AuthMe authentication.

The plugin never sends scripts or inspects a player's computer. Manifests can
request only the bounded actions defined by the independently versioned
[Minecraft Setup Protocol](../protocol/README.md).

> [!IMPORTANT]
> Version `0.x` is under active development. Keep `gate.mode: off` until the
> matching Setup Manager attestation flow is installed and tested.

## How It Works

By default, the plugin validates one manifest. To offer independent choices,
set `profiles.sources` to an ordered list of single-profile files and
`profiles.public-url` to the public HTTPS origin. The first choice also serves
older clients at `manifest.json`.

Serve the published files directly for discovery, or proxy the loopback HTTP
adapter for discovery and setup attestation.

## Install

Download the plugin JAR from the
[GitHub Releases page](https://github.com/lutzseverino/minecraft-setup/releases),
place it in the Paper server's `plugins` directory, and restart the server. The
plugin targets Paper 1.20.1 or newer on Java 17 or newer.

Follow [publish your first setup](docs/usage/tutorials/publish-your-first-setup.md) to
write, validate, and expose the manifest. Keep the login gate off until public
HTTPS discovery and attestation have both been tested.

## Player Flow

Advisory mode sends a chat message. Enforcement disconnects players who
need setup. They can redeem the code while disconnected and log in again.
Codes bind the authenticated player to the approvals at issue. An unchanged
profile and fingerprint stay compliant when another profile changes.

With [Minecraft Admission](../admission/README.md) installed, a new player can
also redeem their invitation code before the first join and skip this step.

Use online mode or follow the [AuthMe 6 instructions](docs/usage/how-to/configure-login-gate.md)
for offline enforcement. The gate checks `minecraftsetup.bypass` on each attempt.

## Configuration

The generated `plugins/MinecraftSetupPublisher/config.yml` starts safely with
publication, HTTP, and login enforcement disabled:

```yaml
manifest:
  source: manifest.json
  publish-on-start: false
publication:
  output: public/manifest.json
http:
  enabled: false
  bind-address: 127.0.0.1
  port: 8765
  trust-forwarded-for: false
gate:
  mode: 'off' # off, advisory, or enforce
  failure-policy: allow # advisory mode only
  challenge-ttl: 10m
messages:
  setup-required: |-
    Open Minecraft Setup Manager, choose this server, and enter code <bold>{code}</bold>.
    The code expires soon.
    Need the app? Download it from https://github.com/lutzseverino/minecraft-setup/releases
```

Paths stay inside the plugin data directory. Use the existing MiniMessage
templates or supply a shared JSON message catalog and HTTPS download URL.

See the [configuration reference](docs/usage/reference/configuration.md) for every
setting and its default.

## Commands

Administrators use `/setuppublisher status`, `/setuppublisher validate`,
`/setuppublisher publish`, and `/setuppublisher reload`. Each command lists
profile IDs and fingerprints. Validation leaves the active set unchanged.

See the
[commands and permissions reference](docs/usage/reference/commands-and-permissions.md)
for command behavior and permission nodes.

## Game And Trust Boundaries

Setup attestation is workflow enforcement, not anti-cheat. A public desktop
client cannot prove that local files remain unchanged after validation.

The plugin never downloads mods or resource packs into the server and never
sends scripts to players. The manifest can describe only bounded protocol
actions. Server-side gameplay still depends on the manifest author choosing a
Minecraft version, loader, mods, resource packs, and configuration that work
together.

With `gate.mode: enforce`, a plugin that cannot start refuses everyone until you
fix it and restart, and one that cannot read setup state admits only players
with the bypass permission. With `gate.authme: true` it also refuses everyone
once AuthMe stops.

## Development

From `publisher/`, follow the [shared setup and validation](../docs/development/README.md).
The build settings in [`pom.xml`](pom.xml) target Java 17 and Paper 1.20.1 or newer.

```bash
./mvnw verify
```

The packaged plugin is written to `target/MinecraftSetupPublisher-<version>.jar`.
Tagged releases follow Romantic Versioning; see
[publish a plugin release](docs/development/how-to/publish-a-release.md).

## Documentation

Start with the [documentation index](docs/README.md). Documentation is organized
by reader intent so durable guidance has one predictable home.

## License

Minecraft Setup Publisher is available under the [MIT License](LICENSE).

## Shared development

Run component commands from `publisher/`. Follow the
[shared setup and validation](../docs/development/README.md) and
[contribution guide](../CONTRIBUTING.md). Future releases use `publisher-v…` tags in
[Minecraft Setup](https://github.com/lutzseverino/minecraft-setup/releases).
