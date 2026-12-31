# Configuration

`plugins/MinecraftSetupPublisher/config.yml` controls publication, the loopback
adapter, login policy, and player-facing messages.

| Key | Default | Meaning |
| --- | --- | --- |
| `manifest.source` | `manifest.json` | Plugin-owned source manifest |
| `manifest.publish-on-start` | `false` | Publish after successful startup validation |
| `profiles.public-url` | `''` | Public HTTPS origin for indexed discovery, e.g. `https://play.example.org` |
| `profiles.sources` | `[]` | Ordered source paths, first is default. Empty uses `manifest.source` |
| `publication.output` | `public/manifest.json` | Atomically written static output |
| `http.enabled` | `false` | Start the built-in loopback adapter |
| `http.bind-address` | `127.0.0.1` | Loopback address; non-loopback values are rejected |
| `http.port` | `8765` | Loopback listener port |
| `http.trust-forwarded-for` | `false` | Trust a proxy-overwritten client IP for per-player rate limits |
| `gate.mode` | `'off'` | `off`, `advisory`, or `enforce`; quote `off` in YAML |
| `gate.authme` | `false` | Check only on confirmed AuthMe login. Required for offline enforcement |
| `gate.identity-forwarding-trusted` | `false` | Legacy setting. Cannot authorize offline enforcement |
| `gate.failure-policy` | `allow` | Login result in `advisory` mode when setup state is unavailable. `enforce` always refuses |
| `gate.challenge-ttl` | `10m` | Setup code lifetime, at most 15 minutes. Invitation codes keep their own |
| `gate.bypass-permission` | `minecraftsetup.bypass` | Permission checked before gating |
| `messages.catalog` | `''` | Shared JSON file. Empty uses MiniMessage |
| `messages.setup-manager-url` | `''` | HTTPS download page required with a catalog |
| `messages.setup-required` | bundled text | First-setup denial message |
| `messages.setup-outdated` | bundled text | Update denial message |
| `messages.service-unavailable` | bundled text | Dependency-failure denial message |

Configured paths are relative to the plugin data directory. Absolute paths and
paths escaping that directory are rejected.

For example, `profiles.sources: [baseline.json, visual.json]` ignores
`manifest.source`. Supply 1–16 manifests with one distinct profile ID each.
Set `profiles.public-url` to the discovery origin without a path.

Without a catalog, player-facing messages support Paper's MiniMessage formatting. The
`messages.setup-required` and `messages.setup-outdated` values must retain the
literal `{code}` placeholder. The plugin inserts the player’s short-lived
setup code as plain text while the surrounding MiniMessage markup is rendered.
The bundled messages lead with how to enter the code in Setup Manager.
They warn that it expires without quoting a duration because templates cannot
read `gate.challenge-ttl`. First-time setup ends with the download address.
For updates, players are asked to close Minecraft and update their setup.

A catalog supplies `defaultLocale`, `locales`, `localeResolution.clientLocalePrefixes`
and `localeResolution.otherwise`. Provide `style.prefix`, `style.separator` and
`style.tones` with `#RRGGBB` colors including `brand`. Under `messages`, give each
key a named `tone` and plain text for every locale. Use both `{url}` and `{code}`
in `setup.required`, and `{code}` in `setup.outdated`. `setup.unavailable` has no
code. Other placeholders are rejected. Kicks put the prefix on its own line.
Chat uses the separator.
