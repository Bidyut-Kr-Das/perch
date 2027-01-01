# Build and release

## Build

Run these from `android/`. Requirements: JDK 17+ (Android Studio's bundled JBR works) and the Android SDK with platform 37.

```bash
./gradlew testDebugUnitTest      # unit tests: crypto (RFC test vectors), vault format, loans, parser, domains, CSV and Credential Exchange import, Track math, JSON and migration, reminders, Library sync rules, the scanner's hold-still rule, and the check that keeps Vault off the network
./gradlew lintRelease            # Android lint; fails on errors such as calling an API newer than minSdk 28
./gradlew assembleDebug          # android/app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease        # R8 full optimization + resource shrinking. Add -PlibraryApi=https://... for the Library's server
```

The app has the `INTERNET` permission for the Library. `VaultOfflineTest` keeps passwords away from it: only the `net` package may open connections, only the Library may use that package, and neither may touch vault data except for the Library's own key.

### Trying it on a phone

Two builds talk to a server on this PC instead of the real one (start it with `go run .` in `backend/`, then `adb reverse tcp:8080 tcp:8080`):

Both install as "Perch test", a separate app with its own data:

- `./gradlew assemblePreview`: as fast as a release, signed with the local debug key. Judge speed only in this one. `-Pspeed` adds a screen with made-up data to measure scrolling with (`android/app/src/speed/`).
- `./gradlew assembleDebug`: much slower. Screenshots work in it.

### Signed release

Release signing reads environment variables, so no key ever goes into git:

```bash
export VAULT_KEYSTORE=/path/to/release.jks
export VAULT_KEYSTORE_PASSWORD=...
export VAULT_KEY_ALIAS=...
export VAULT_KEY_PASSWORD=...
./gradlew assembleRelease        # android/app/build/outputs/apk/release/app-release.apk
```

Create the key once:

```bash
keytool -genkeypair -keystore release.jks -alias perch -keyalg RSA -keysize 4096 -validity 10000
```

Keep the key safe. Every update has to be signed with the same key, or Android refuses to install it over the old version. Increase `versionCode` in `android/app/build.gradle.kts` for each release.

### Release on GitHub

A push to `main` that changes `android/` only runs the tests. A tag makes the release: CI builds the signed APK and publishes it with its SHA-256.

1. Raise `versionCode` and `versionName` in `android/app/build.gradle.kts`, add the version to `CHANGELOG.md` as `## 0.5.0: Title (date)` with what is new under it, and commit. They become the title and note of the release; without them the release stops.
2. Push the commit, then the tag:

```bash
git push
git tag v0.2.0
git push origin v0.2.0
```

It needs these repository secrets, and stops with an error without them:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | The keystore file as base64 text |
| `KEYSTORE_PASSWORD` | Its password |
| `KEY_ALIAS` | The alias, `perch` |
| `KEY_PASSWORD` | The password again |

## Sign in with Google

Google signs people in only for apps it knows. In the Google Cloud project that holds the web client ID (`GOOGLE_WEB_OAUTH_CLIENT_ID` on the server, `GOOGLE_CLIENT_ID` in `app/build.gradle.kts`; the two must be the same), create one OAuth client of type Android for each app:

| App | Package name | SHA-1 of its signing key |
|---|---|---|
| Perch | `dev.local.perch` | `8D:F2:31:06:42:41:AA:40:DD:69:91:D4:BB:A7:FC:63:B6:5C:BB:E0` |
| Perch test | `dev.local.perch.test` | Your own debug key: `apksigner verify --print-certs app-preview.apk` |

Nothing from these two goes into the code. Deploy the server before releasing an app that has the button.

## Importing passwords

To move passwords in from Google Password Manager: in Perch go to Settings, Import passwords, Choose an app, and pick Google Password Manager when Android asks. This uses Android's Credential Exchange (the `androidx.credentials.providerevents` library with its Play services part, which adds about 1.4 MB and no permissions; the passwords pass through a temporary file in Vault's own cache that the library deletes). A CSV export from passwords.google.com also works: same place, "Use a CSV file". Delete the CSV afterwards, because it is plain text.

## Design notes

Specs and plans for each section are in [superpowers/](superpowers/). Open work is in [backlog.md](backlog.md).

## Licenses

- Doto and Schibsted Grotesk fonts: SIL Open Font License 1.1 (`android/licenses/`).
- Brand marks: Simple Icons, CC0 1.0.
- BIP39 English word list: from the Bitcoin BIPs repository.
- Bouncy Castle: MIT-style license.
- AndroidX Credentials and Google Play services client libraries: Apache 2.0 and the Android SDK terms.
