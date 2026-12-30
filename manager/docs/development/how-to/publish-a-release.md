# Publish an Application Release

Use this guide to verify the existing updater key, configure protected
release secrets, publish a tagged prerelease, and verify the update channel.

## Steps

Run commands from `manager/`. Follow the [shared release gates](../../../../docs/development/component-releases.md) before any publication.

1. Confirm custody of the private key matching the public key in
   `src-tauri/tauri.release.conf.json`. Exercise recovery of the key and its
   password from secure backups before continuing. Never commit the private
   key, its password, `.env` files, certificates, or credentials.

2. In GitHub repository settings, create a `release` environment. Store the
   private key content as `TAURI_SIGNING_PRIVATE_KEY` and the password as
   `TAURI_SIGNING_PRIVATE_KEY_PASSWORD` environment secrets. Prefer a required
   reviewer and restrict deployment to version tags. GitHub documents
   [environment protection and secrets](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments).

   With GitHub CLI authenticated, the key secret can be read from standard input
   without placing it in shell history:

   ```bash
   gh secret set --env release TAURI_SIGNING_PRIVATE_KEY < ~/.tauri/minecraft-setup-manager.key
   gh secret set --env release TAURI_SIGNING_PRIVATE_KEY_PASSWORD
   ```

3. Enable GitHub immutable releases, protect `manager-v*` tag creation with a repository
   ruleset, and require review for changes to the release workflow, updater
   public key, and update-channel tooling. Updater signing does not protect a
   workflow that an attacker can change before a trusted tag is built.

4. Set the next application version consistently in `package.json`,
   `src-tauri/Cargo.toml`, and `src-tauri/tauri.conf.json`. Run the complete local
   checks before tagging:

   ```bash
   npm ci
   npm run check
   npm run check:updater-config:release
   cargo fmt --manifest-path src-tauri/Cargo.toml --all -- --check
   cargo test --manifest-path src-tauri/Cargo.toml --all-targets --all-features
   cargo clippy --manifest-path src-tauri/Cargo.toml --all-targets --all-features -- -D warnings
   ```

5. Create and push the matching tag for the new version.

   ```bash
   version=$(node -p "require('./package.json').version")
   tag="manager-v$version"
   git tag "$tag"
   git push origin "$tag"
   ```

   The workflow validates first, builds signed updater artifacts for every
   supported package, assembles and checks the draft `latest.json`, publishes the
   GitHub prerelease, and finally promotes the update channel with an optimistic
   blob-SHA update. An older concurrent release cannot roll the channel back.

## Verification

1. Confirm the GitHub release is public, still marked **Pre-release**, and has
   the [installers, updater artifacts and signatures](../../usage/reference/application-updates.md#release-contract).
   Record the asset names and GitHub SHA-256 digests for native acceptance.
2. Check that the channel serves the release's `latest.json` with the correct
   version, five installer-aware keys and matching signatures.
3. Install the previous updater-enabled release that reads this channel.
   If none exists, install the new release manually as the
   [baseline for its successor](../../usage/reference/application-updates.md#bootstrap-state).
   Defer steps 4 and 5 until then. Otherwise, confirm the
   previous release discovers the candidate without blocking the setup wizard.
4. Choose **Later** and confirm nothing downloads. Reopen the update surface,
   choose **Update and restart**, observe progress, and confirm the reopened app
   reports the new version as current.
5. Repeat for macOS Apple Silicon, macOS Intel, Windows NSIS, Linux AppImage, and
   Linux DEB. Confirm expected OS authorization or trust prompts rather than
   describing them as updater-signature failures.
6. In a disposable test channel/key setup, alter a signed artifact byte and
   confirm Tauri refuses installation. Never replace an asset in the real
   versioned release to perform this test.

## Notes

- Key rotation requires a transition release signed by the old private key and
  embedding the new public key. Do not replace the configured key without that
  migration.
- Apple Developer ID/notarization and Windows Authenticode are separate operator
  projects. Until configured, keep the operating-system warning in the README
  and release notes.
- If publication succeeds but channel promotion fails, rerun only the failed
  `finalize` job. Its public-release validation and channel update are
  idempotent; rerunning all bundle jobs against an already-public release is not.
