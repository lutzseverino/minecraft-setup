# Minecraft Setup Publisher changes

## 0.2.0

This release brings the setup check to offline servers that use AuthMe, lets you offer several setup profiles, and lets invited players report their setup before their first join. With `gate.mode: enforce`, a failure now keeps players out instead of letting them in.

**Needs:** Paper 1.20.1 or newer and Java 17 or newer. AuthMe 6 is needed only to check setup after AuthMe sign-in, which offline servers must use to enforce it. Minecraft Admission 0.1.0 is optional. Setup Manager 0.1.4 works with setup codes and gets the first profile. Choosing a profile and sending an invitation code need Setup Manager 0.2.0, which comes out after this release.

### Before you upgrade

- **Offline servers behind a proxy:** `gate.identity-forwarding-trusted: true` no longer allows `gate.mode: enforce` when `online-mode=false`. Install AuthMe 6 with `preventOtherCase: true` and set `gate.authme: true`, or change `gate.mode` to `advisory` or `off`. Otherwise nobody can join after the upgrade, operators included.
- **Failures now keep players out:** with `gate.mode: enforce`, nobody can join if the plugin cannot start. If it runs but cannot read who has finished setup, only players with the bypass permission can join. `gate.failure-policy` now applies only to `advisory`. If you prefer to let players in during a failure, use `gate.mode: advisory`.
- **Check that `config.yml` is valid YAML:** if it cannot be read, nobody can join, whatever the gate mode was. Before, the plugin used its default settings, with the gate off.
- **Keep files inside the plugin folder:** the plugin no longer starts if `manifest.source` or `publication.output` passes through a symbolic link that leads outside `plugins/MinecraftSetupPublisher`. Move those files inside and point your web server there.
- **Check direct download links in your manifest:** they must use `https://` and a public address. Some reserved IP ranges, unusual ways of writing an IP address and invalid ports were accepted before and now stop the plugin from starting. Modrinth resources are not affected.
- **Update your web server for Setup Manager 0.2.0:** it asks for `/.well-known/minecraft-setup-manager/profiles.json` first. If you publish one manifest, that address must answer with a real 404. Setup files must be served as `application/json`. If you use the plugin's HTTP adapter, also forward `profiles.json` and `manifests/`. The [reverse proxy guide](https://github.com/lutzseverino/minecraft-setup/blob/publisher-v0.2.0/publisher/docs/usage/how-to/configure-reverse-proxy.md) has an nginx example.

Then replace the JAR, restart, check the console and run `/setuppublisher status`. Your settings and messages stay as they are, and the new settings are off by default. Players who already reported the current setup don't have to do it again.

### New

- **Setup check after AuthMe sign-in:** set `gate.authme: true` to check players only once AuthMe has confirmed them. If AuthMe stops while you enforce setup, nobody can join until you restart, and players who haven't signed in are disconnected. See [configure the login gate](https://github.com/lutzseverino/minecraft-setup/blob/publisher-v0.2.0/publisher/docs/usage/how-to/configure-login-gate.md).
- **Several setup profiles:** list 1 to 16 manifests in `profiles.sources`, each with one profile, and set `profiles.public-url` to your public HTTPS address. The first is the default. Changing one profile doesn't affect players who use another.
- **Invitation codes:** with Minecraft Admission installed, new players can send their invitation code from Setup Manager before their first join, so they aren't disconnected to fetch a setup code. There is nothing to configure.
- **Messages in several languages:** set `messages.catalog` to a shared JSON file and `messages.setup-manager-url` to your download page. Players see the text in their game language.
- `/setuppublisher` commands now list every profile with its fingerprint.

### Fixed

- A failed `/setuppublisher reload` keeps the previous setup running. Before, it switched the plugin off and let everyone in.
- Setup codes no longer appear in the server log. They are replaced with `[REDACTED]`.
- A refusal message with invalid formatting no longer lets the player in.
- Some valid public download addresses are no longer refused.
