# Aurral TV

Google TV / Android TV app that shows a self-hosted [Aurral](https://github.com/lklynet/aurral) full screen,
laid out like the desktop site and driven entirely by the remote.

## Install

1. On the TV: Settings > System > About, click **Android TV OS build** seven times, then turn on
   **Network debugging** (or **Wireless debugging** and pair) in Developer options.
2. Connect with ADB AppControl and install `aurral-tv-1.1.0.apk`.
3. Open **Aurral TV** and enter your server address, e.g. `http://192.168.1.50:3001`.

### One-time setting for self-updates

Allow **Aurral TV** to install unknown apps: Settings > Apps > Security & restrictions > Unknown sources
(on some TVs: Settings > Device Preferences > Security & restrictions). If your TV has no such screen,
run this in ADB AppControl's console:

    adb shell appops set com.aurral.tv REQUEST_INSTALL_PACKAGES allow

## Remote

| Button | Action |
|---|---|
| Arrows | Move the highlight. On the seek and volume bars, Left/Right adjusts |
| OK | Click |
| Hold OK | Item options menu (play, queue, add to playlist and so on) |
| Menu | Item options menu |
| Back | Close a menu or dialog, else go back a page. Twice on the first page exits |
| Hold Back or Menu | Settings: server URL, screen size, check for updates |
| Play/Pause, Next, Previous | Player controls |

## Screen size

**Auto** lays the page out 1920 px wide, like a desktop browser (about 9 cards a row) on both 4K and
1080p. If text is too small from the couch, choose 115% or 130% in Settings.

## Releases and self-updating

The app checks this repository's latest release when opened. **The repository must be public**, as the
app has no GitHub login.

### One-time: signing secrets

Every release must be signed with the same key or Android refuses the update. In PowerShell, from the
folder holding `debug.keystore` (keep that file private and backed up, never commit it):

    [Convert]::ToBase64String([IO.File]::ReadAllBytes("debug.keystore")) | gh secret set KEYSTORE_BASE64 -R Helldodger85/aurral-tv
    gh secret set KEYSTORE_PASSWORD -R Helldodger85/aurral-tv --body "android"
    gh secret set KEY_ALIAS -R Helldodger85/aurral-tv --body "androiddebugkey"
    gh secret set KEY_PASSWORD -R Helldodger85/aurral-tv --body "android"

Without `gh`: repository **Settings > Secrets and variables > Actions > New repository secret**, adding
the four names above.

### Publishing a new version

1. In `app/build.gradle.kts`, raise `versionCode` and `versionName` (e.g. `3`, `1.2.0`).
2. Commit, then `git tag v1.2.0` and `git push origin main v1.2.0`.
3. The **Build and release APK** workflow attaches the APK to a new release. TVs offer it on next open.

## Build locally

Android Studio Rabbit 2 (2026.2.2) or newer: **Open** this folder, then
**Build > Generate App Bundles or APKs > Generate APKs**. A build made on your own PC is signed with that
PC's debug key and will not install over a released copy.

## Good to know

- Leaving the app pauses playback.
- Self-signed HTTPS certificates are rejected. Use a trusted certificate, or plain http on LAN/Tailscale.
- Blank page: update **Android System WebView** on the TV.
- Focus navigation lives in `app/src/main/assets/tv.js`.
- Updates use [android-app-auto-update](https://github.com/adam-stott-dev/android-app-auto-update) (MIT).
