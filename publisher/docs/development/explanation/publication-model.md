# Publication model

Startup and reload validate and activate all configured sources.
`manifest.publish-on-start` also writes static files. Command validation is
read-only. A publish command validates again before changing anything.

Single mode preserves the source bytes at `publication.output`. Indexed mode
validates each one-profile manifest, revalidates its normalized canonical
bytes and checks the generated index against the bundled v1 schema.

The publisher links complete immutable `manifests/<fingerprint hex>.json`
files beside the output, replaces the legacy output with the first choice,
then atomically renames `profiles.json` last. Different bytes at an existing
immutable path abort publication. A failed index switch restores the legacy
output and leaves the previous approvals active. Use a filesystem supporting
hard links and atomic renames for indexed publication.

Loopback discovery retains earlier immutable documents across reloads. The
index has its own ETag. In single mode it returns 404 so clients fall back
to `manifest.json`. A reverse proxy owns public HTTPS.
