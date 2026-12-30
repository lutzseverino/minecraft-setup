# Publish Your First Setup

## Goal

Install the plugin, validate a server setup manifest, and publish it for a web
server or reverse proxy to expose over HTTPS.

## Prerequisites

- A Paper server running Java 17 or newer.
- A built plugin JAR.
- An HTTPS web server or reverse proxy for public discovery.

## Steps

1. Put the plugin JAR in the Paper server's `plugins` directory.
2. Start Paper to create `plugins/MinecraftSetupPublisher`, and leave it running.
3. Edit `manifest.json` there. Set your server's names, address, Minecraft
   version and loader, and list its mods or packs under `resources`. See a
   [Fabric example with resources](../../../../protocol/fixtures/v1/valid/fabric-resources.json)
   and the [manifest rules](../../../../protocol/spec/v1/manifest.md).
4. Run `setuppublisher validate` in the console. Fix any error it reports and
   run it again before restarting, because the plugin doesn't start with an
   invalid manifest.
5. Run `setuppublisher publish`.
6. Expose `plugins/MinecraftSetupPublisher/public/manifest.json` at
   `/.well-known/minecraft-setup-manager/manifest.json` over public HTTPS, on
   the host name players use to join. For nginx, add this to its HTTPS `server`
   block:

   ```nginx
   location = /.well-known/minecraft-setup-manager/manifest.json {
       alias /path/to/paper/plugins/MinecraftSetupPublisher/public/manifest.json;
   }
   # The desktop app asks for this first and needs a real 404.
   location = /.well-known/minecraft-setup-manager/profiles.json {
       return 404;
   }
   ```

   If the web server cannot read that folder, use the
   [HTTP adapter](../how-to/configure-reverse-proxy.md) instead.
7. Enter the Minecraft server address in Minecraft Setup Manager and review the
   published setup.

## Result

The validation command prints a fingerprint, the published file exists, and the
desktop app can discover the same manifest from the server address.

To offer a changed setup, edit `manifest.json`, change its `manifestVersion` and
run `setuppublisher publish` again.
