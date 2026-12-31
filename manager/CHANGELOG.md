# Minecraft Setup Manager changes

## 0.2.0

Setup now takes fewer steps, new players can use their invitation code, and you can choose between the profiles a server offers. An interrupted setup no longer leaves you with half-changed files.

**Needs:** Windows, Linux, or macOS on Apple Silicon or Intel, with the Minecraft Launcher or SKlauncher 3.2. SKlauncher 4.0 is not supported. Choosing between separately published profiles and sending invitation codes work with servers that run Setup Publisher 0.2.0. Invitation codes also need Minecraft Admission 0.1.0. Setup codes still work with Setup Publisher 0.1.0.

### Before you upgrade

- **Install this version by hand.** Versions 0.1.3 and 0.1.4 cannot find it. Download it from the [Minecraft Setup releases](https://github.com/lutzseverino/minecraft-setup/releases). Your saved servers are kept.
- Your system may warn you about the installer, because it isn't signed by a recognized publisher or notarized. [Check the download](https://github.com/lutzseverino/minecraft-setup/blob/manager-v0.2.0/manager/docs/usage/reference/application-updates.md#release-contract) before you open it.
- **If you run a server:** the app now asks for `profiles.json` before `manifest.json`, in the same folder. If you offer a single manifest, `profiles.json` must answer with a real 404. Setup files must be served as `application/json`. Setup versions with characters such as a space or `+`, and downloads from non-public addresses, are now refused.

### New

- **Shorter setup:** one press sets everything up, checks it and sends your code. If you have used a server before, the app fills in its address and goes straight to the steps with your last launcher and profile.
- **Invitation codes:** new players can type the code they were sent before joining for the first time. Minecraft asks for the same code again when you join. If you forgot it, you can send it from the last screen.
- **Profiles:** choose one of the profiles the server offers and switch later without adding the server again.
- **Manual setup:** pick a game folder and check its files against a profile without changing anything. You can send your code from there too.
- **No need to run Minecraft first:** if the server's Minecraft version is missing, the app gets its version file from Mojang. Open your launcher once and close it before setup, then press **Play** afterwards to download the game.
- **Catalan**, plus corrected Spanish texts.
- Problems appear next to the button you pressed and say what to do.

### Fixed

- If setup fails, your previous setup is restored. If the app or computer stops halfway, open the app again before playing so it can recover, even offline. Files you changed yourself are left alone.
- The window no longer freezes during setup.
- If both launchers are found, the app asks which one you use instead of guessing.
