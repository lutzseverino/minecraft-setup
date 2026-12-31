# Publish an Application Release

`manager-v<version>` must match `package.json`, `src-tauri/Cargo.toml` and
`src-tauri/tauri.conf.json`. Keep both lockfiles in sync.

The `release` environment accepts only `*-v*` tags and has no required reviewer.
Its `TAURI_SIGNING_PRIVATE_KEY` secret must match the public key in
`src-tauri/tauri.release.conf.json`. For an encrypted key, set
`TAURI_SIGNING_PRIVATE_KEY_PASSWORD` there too. To rotate keys, sign a
transition release containing the new public key with the old private key.

## Verification

1. Check that **Latest** has both macOS installers and updater archives, the
   Windows installer, Linux AppImage and DEB, and the five
   [detached signatures](../../usage/reference/application-updates.md#release-contract).
2. Compare the release's `latest.json` with the
   [update channel](https://raw.githubusercontent.com/lutzseverino/minecraft-setup/update-channel/latest.json).
   Check the version, five installer URLs and matching signatures.
3. On each platform, confirm the previous version offers the update, defers it
   on **Later** and installs it on **Update and restart**. Install the
   [first version on this channel](../../usage/reference/application-updates.md#bootstrap-state)
   manually.

If channel promotion fails after publication, re-run the failed `finalize` job.
It verifies the public assets again and leaves a newer channel version alone.
