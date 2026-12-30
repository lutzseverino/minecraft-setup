# Test the live AuthMe gate

Use Node.js 24 and Java 25. From the repository root, set `JAVA_25_HOME`
(or pass `--java /path/to/bin/java`). Only pass `--accept-eula` if you
accept the [Minecraft EULA](https://aka.ms/MinecraftEULA).

```sh
node publisher/integration/run.mjs --self-test --artifacts /path/to/cache --accept-eula
node publisher/integration/run.mjs --plugin /path/to/MinecraftSetupPublisher.jar --artifacts /path/to/cache --accept-eula
```

The self-test exercises the offline client, AuthMe registration and login,
a console kick and temporary LuckPerms permissions without the publisher.
The second command requires a build with the AuthMe gate. It also checks
localized kicks, HTTP redemption, publication changes, bypass and log privacy.
Use `--catalog /path/to/catalog.json` to replace the bundled example.

Each run starts one temporary loopback server and removes it on exit.
`--keep-logs` saves console output and the server log in the artifacts directory. Treat failed
runs as sensitive because a leaked setup code may appear in the output.

The runner downloads missing JARs and checks SHA-256 every time. For offline
use, prefill the cache with Paper 26.3 build 244, AuthMe 6.0.1 Paper and
LuckPerms Bukkit 5.5.71 using the [pinned filenames](../../../integration/server.mjs).
Pass `--server-template /path/to/server` pointing to a trusted server already
started with those versions. Only `libraries`, `cache`, `versions` and
`plugins/LuckPerms/libs` are copied. Offline update checks may log warnings.
