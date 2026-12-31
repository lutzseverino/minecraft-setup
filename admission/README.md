# Minecraft Admission

Minecraft Admission lets invited players join an offline-mode Paper server.
A player enters a single-use code before signing in with AuthMe. Membership
starts only after successful authentication. Returning members skip the dialog.
If the server also runs the [setup publisher](../publisher/README.md), players
type the same code in Setup Manager first to report their setup.

Use Paper with the 1.21.11 dialog and configuration APIs or newer, the Java
version required by your server (at least 21), and AuthMe 6. The target setup
uses Paper 26.3, AuthMe 6.0.1 and LuckPerms. The setup publisher is optional.

> [!WARNING]
> Back up the vanilla whitelist before installing. Admission keeps it on and
> empty. Each start records and removes every entry, including manual additions.
> A failed start empties it too. Entries it cannot record go to the server log.
> If startup fails, nobody can join, even operators. Check the console, fix
> the problem and restart.

Put `MinecraftAdmission-<version>.jar` from
[Releases](https://github.com/lutzseverino/minecraft-setup/releases) in
`plugins/`, restart, and issue the first owner's invitation from the console.
Follow [Install and invite the owner](docs/usage/how-to/install.md) and the
[operator reference](docs/usage/reference/operations.md) for permissions,
recovery, messages and backups.

Build with `npm run check:admission` from the repository root or
`./mvnw verify` here on JDK 21. The JAR appears in `target/`.
See the [MIT license](LICENSE).

## Releases

`admission-v<version>` matches the project version in `pom.xml`. The release
contains exactly `MinecraftAdmission-<version>.jar` and its `.sha256` file.
Download both files to the same directory and run
`sha256sum --check MinecraftAdmission-<version>.jar.sha256` with the released
version. Test [owner admission](docs/usage/how-to/install.md) on a clean
Paper test server.
