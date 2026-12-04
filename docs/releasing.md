# Releasing

A `v*` tag runs `.github/workflows/build-portable.yml`: tests, the Mac and Windows portable
builds, the Android APKs, then a GitHub Release with `SHA256SUMS` and `SHA256SUMS.sig`.

## Update signing (Mac, Windows and Android updaters)

| Secret | What it is |
|---|---|
| `LOY_UPDATE_SIGNING_KEY` | Ed25519 secret from `python tools/sign_release.py keygen`. Signs `SHA256SUMS`. Its public half is `UPDATE_PUBLIC_KEY_HEX` in `app/update_signing.py` and `ReleaseCheck.PUBLIC_KEY_HEX` on Android (a test keeps them equal). |

Both updaters refuse a download unless `SHA256SUMS` carries a valid signature from this key and
lists the file with a matching SHA-256.

## Signed Android APKs (for the Android in-app updater)

Built only on a tag, and only when these secrets exist. Without them a release ships debug APKs
only, and phones find no Android update.

| Secret | What it is |
|---|---|
| `LOY_ANDROID_KEYSTORE_B64` | The release keystore, base64: `base64 -i "$HOME/Library/Application Support/LOY Studio/signing/loy-release.jks" \| pbcopy` |
| `LOY_ANDROID_STORE_PASSWORD` | Its password: `security find-generic-password -s loy-android-release -a loy-release -w` |
| `LOY_ANDROID_KEY_ALIAS` | Optional, defaults to `loy-release`. |

The release then carries `LOY-Studio-Android-{arm64-v8a,universal}.apk` instead of the debug APKs.
The phone picks the one for its CPU, never a `*-debug.apk`, checks the signed checksum and that the APK has the same signing key as the
installed app, and hands it to Android's installer, which asks the user to confirm.

A phone running a debug build (signed with a development key) can't take release updates: Android
refuses a different signing key. Moving it to the release build is a one-time uninstall and
reinstall, which clears the app's data, so back it up first.

Locally, `./gradlew :app:assembleProdRelease` signs with the same key when the keystore is in
`~/Library/Application Support/LOY Studio/signing/` and its password is in the login Keychain.

## One Android app

Users install **LOY Studio** (`io.github.wahdanz.loystudio`). **LOY Dev** (`.dev`, amber icon) is the
development build: it installs beside it with its own data, is built by CI as an artifact, and is
never attached to a release or offered by the updater.

Moving data between the two (or from the old "LOY Next" build, or across the one-time debug →
release reinstall): Settings › Backup & restore › Save backup… in the old app, then Restore… in the
new one. Settings and layouts are replaced, meetings are added; Mac pairing and API keys are not in
the file, so join the Mac again afterwards.
