# Test live admission

Run the real login sequence against Paper 26.3, AuthMe 6.0.1, LuckPerms and
the setup gate. Unit tests cannot prove the event order between plugins.

## Steps

1. Install Node.js 24 and Java 25, and set `JAVA_25_HOME` (or pass
   `--java /path/to/bin/java`).
2. Build both plugins from the repository root:

   ```sh
   npm run check:admission
   npm run check:publisher
   ```

3. Run the test. Only pass `--accept-eula` if you accept the
   [Minecraft EULA](https://aka.ms/MinecraftEULA).

   ```sh
   node admission/integration/run.mjs \
     --plugin admission/target/MinecraftAdmission-0.1.0.jar \
     --setup-plugin publisher/target/MinecraftSetupPublisher-0.1.0.jar \
     --artifacts /path/to/cache --accept-eula
   ```

## Verification

Every line starts with `PASS` and the exit status is 0. Three independent
groups run at once, each on its own temporary loopback server:

- `gate`: refusals, wrong and cancelled codes, and order before the setup gate.
- `people`: AuthMe's own dialogs, private codes, permissions, revocation and
  recovery.
- `restart`: persistence, whitelist correction and damaged records.

## Notes

- Use `--group <name>` for one group and `--catalog /path/to/messages.json`
  for a deployment's own texts.
- Allow about 5 GB of free memory. Servers are removed on exit.
- Downloads, checksums and offline use follow the
  [publisher's live test](../../../../publisher/docs/development/how-to/test-live-gate.md),
  whose client and server helpers this one reuses.
