# Perch

Perch is a private Android app for the owner, family and friends. Its password section is called Vault.

| Folder | What |
|---|---|
| `android/` | The Android app (Kotlin, Jetpack Compose). CI builds it, and only when `android/` changes. |
| `backend/` | The Go server for the Library, deployed to Vercel from this folder. See [backend/README.md](backend/README.md). |

A private Android password manager and money tracker (EMIs, Metro card, passes, payments, monthly spending). Passwords and money stay on the phone; only the Library uses the internet. It is meant to be sideloaded for the owner, family and friends.

- **Passwords**: suggested right below the login field while you sign in to apps and websites, through Android autofill. New logins are offered for saving.
- **Track**: one tab for everything money that repeats, plus a monthly spending total.
  - **Loan** cards are added by typing one line, like `axis car 12450 on 5th till mar 2029`. Vault reminds you 3 days before each EMI, and again on the due day if it isn't marked paid. "Mark paid" works straight from the notification.
  - **Balance** cards (like the Metro card) keep a balance. Recharging counts as spending; a ride only uses the card's balance. A daily notification at the card's time asks "Metro today?" with your own fare buttons. A ride never takes the card below zero.
  - **Pass** cards count down to a valid-till date; renewing asks for the new date. **Pay** cards remind you to pay someone by a date, once or monthly.
  - **Spent** logs a one-off expense. Every money movement is one entry in a log, so balances and the month total always agree.
  - Swipe a loan or a Pay card right to pay it. Payments land in **Paid** (top of Track), where a left swipe undoes one. Entries clear a month after paying, or a month after a loan's last EMI; the monthly totals keep them.
- **Library**: hold the phone over a book. It finds the cover, takes the picture by itself, reads the text on the phone and asks the server which book it is; one tap adds it. Every change shows at once, works offline and is sent later. When the text does not say enough, the server asks for the photo and Google's Gemini reads the cover; its answer is only used to search the book databases. Photos can also be picked from the gallery, several at once. Scans made offline wait in a queue with their photo. There is no sign-in: the app makes its own secret key, which is encrypted in the vault and therefore in the backup.
- **Backup**: an encrypted file in your Google Drive, written through Android's file picker. The Drive app does the uploading, so Vault never talks to the network.

Design: `docs/superpowers/specs/2026-12-16-vault-app-design.md`. Plan: `docs/superpowers/plans/2026-12-16-vault-app.md`.

## Build

Run these from `android/`. Requirements: JDK 17+ (Android Studio's bundled JBR works) and the Android SDK with platform 37.

```bash
./gradlew testDebugUnitTest      # 94 unit tests: crypto (RFC test vectors), vault format, loans, parser, domains, CSV and Credential Exchange import, Track math, JSON and migration, reminders, Library sync rules, the scanner's hold-still rule, and the check that keeps Vault off the network
./gradlew lintRelease            # Android lint; fails on errors such as calling an API newer than minSdk 28
./gradlew assembleDebug          # android/app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease        # R8 full optimization + resource shrinking. Add -PlibraryApi=https://... for the Library's server
```

The app has the `INTERNET` permission for the Library. `VaultOfflineTest` keeps passwords away from it: only the `net` package may open connections, only the Library may use that package, and neither may touch vault data except for the Library's own key.

### Trying it on a phone

Two builds talk to a server on this PC instead of the real one (start it with `go run .` in `backend/`, then `adb reverse tcp:8080 tcp:8080`):

- `./gradlew assemblePreview`: as fast as a release, signed with the local debug key, the same app as the real one.
- `./gradlew assembleDebug`: "Perch test", a separate app with its own data. Screenshots work in it.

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
keytool -genkeypair -keystore release.jks -alias vault -keyalg RSA -keysize 4096 -validity 10000
```

Keep the key safe. Every update has to be signed with the same key, or Android refuses to install it over the old version. Increase `versionCode` in `android/app/build.gradle.kts` for each release.

### CI (GitHub Actions)

`.github/workflows/ci.yml` does two things:
- On every push and pull request to `main`, it runs the unit tests and the R8 release build.
- On a `v*` tag, it also builds the signed APK and publishes a GitHub release with the APK and its SHA-256.

A push alone never makes a release. To make one, raise `versionCode` and `versionName`, commit, then:

```bash
git push
git tag v0.2.0
git push origin v0.2.0
```

The tag build needs these repository secrets, and stops with an error without them:
- `KEYSTORE_BASE64`: the output of `base64 -w0 release.jks`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

## Install and first run

1. Copy the APK to the phone and install it. Allow "install unknown apps" for your file manager once.
2. Create a master password, 10 or more characters. Nobody can reset it, so write it on paper.
3. Write down the 24-word recovery code. It opens your backup if you forget the password. Anyone holding it can also open the backup, so store it like a spare house key.
4. Turn on fingerprint unlock.
5. Tap "Set as autofill service". In Chrome, open Settings, then Autofill services, then turn on "Autofill using another service", and restart Chrome.
6. Choose a backup location in Google Drive.

To move passwords in from Google Password Manager: in Vault go to Settings, Import from another password manager, and choose Google Password Manager when Android asks. This uses Android's Credential Exchange (the `androidx.credentials.providerevents` library with its Play services part, which adds about 1.4 MB and no permissions; the passwords pass through a temporary file in Vault's own cache that the library deletes). A CSV export from passwords.google.com also works: same tile, "Or import a CSV file". Delete the CSV afterwards, because it is plain text.

## Security model

| Thing | Protection |
|---|---|
| Passwords at rest | AES-256-GCM under a random vault key. The vault key is wrapped three ways: by the master password (Argon2id, 64 MiB, at least 3 passes, tuned per device), by the recovery code (HKDF), and by a hardware Keystore key that needs a fresh strong fingerprint match, which a new fingerprint enrollment invalidates. |
| Track (loans, cards, spending log) | AES-256-GCM under a hardware Keystore key with no user auth, so reminders and notification buttons work while locked. Readable on an unlocked phone, by design. |
| Backup file | Same format as the vault: the header is authenticated by the body's GCM tag, and invalid Argon2 parameters are rejected before any work is done. |
| Network | Only the Library uses it. A unit test fails if code that handles passwords could reach the network. Google's on-device text reader may send its own usage statistics, never the picture or text. Photos of covers whose text is not enough go through the server to Google's Gemini; the server does not keep them. |
| Screen | `FLAG_SECURE` in release builds: no screenshots, blank in recents. Every Vault window is excluded from autofill, so no other autofill service sees the master password. |
| Keyboard | Every field sets `IME_FLAG_NO_PERSONALIZED_LEARNING` (Gboard shows its incognito icon), with autocorrect off. |
| Clipboard | Copies are marked sensitive and cleared after 30 s. |
| Phishing | Websites match by registrable domain only (`google.com.evil.io` never gets a google.com login; `alice.github.io` and `mallory.github.io` are different sites). The site comes from the login field itself, so a field in a cross-origin iframe gets the iframe's domain, not the page's. Pages that are not https get nothing filled automatically. Apps match by package plus signing-certificate SHA-256, recorded when you link the app. Browsers are never linked as apps. |
| Lock | Locks when the screen turns off, and after 60 s (configurable) away from the app. After 5 wrong passwords, waits grow from 30 s up to 1 h. Changing the master password needs the current one. |
| Android backup | `allowBackup=false`, and data extraction rules exclude everything. |

Not protected: a rooted or malware-infected phone while the vault is unlocked.

Known limit: Android's file picker gives one file, and rewriting it empties the file first. If a backup write fails midway (for example the Drive app crashes), the previous backup in that file is damaged. Vault reads the file back after every write and shows "Needs attention" if it doesn't match. Use "Back up now" in Settings to rewrite it.

## What has been verified

These were verified on an Android 15 emulator (API 35, Google Play image):

- **Onboarding**: master password, recovery words, the fingerprint step (it skipped correctly with no fingerprint enrolled), the autofill step, and choosing a backup location in the system picker. The backup file was written.
- **Unlocking**: a wrong password is rejected and the right one unlocks. The vault auto-locks after 60 s.
- **Adding a loan**: the one-line input turns each part into a chip, switches to the number pad for numbers, and shows the summary line. The notification permission prompt appeared.
- **Swipe-to-pay**: marks the EMI paid, and the next due date moves forward.
- **Logins**: adding, editing, generating a password, hold-to-show and copying (Android shows a "Copied" bubble without the content) all work. Real logos appear for GitHub and Axis Bank.
- **Autofill on a native app form (Settings, Wi-Fi password)**:
  - while locked, it shows "Unlock Vault", which opens the master-password card
  - after unlocking, "Search vault" lets you pick a login, confirm it, and fill
  - next time, the linked app gets its login suggested directly, after the signing certificate is checked
- **Recovery code**: it survives rotating the phone. If the app is killed before the code is confirmed, a new code is issued after unlocking, so a code you never saw can't be the one that counts.
- **Release build (R8)**: installs and runs. Vault creation and adding a loan work, and screenshots come out black (the screenshot block is on).

- **Fingerprint** (with the emulator's simulated sensor): turning it on in Settings, and unlocking on a cold start and after the screen turns off. The prompt appears by itself.
- **Reminders**:
  - after the clock passed 09:00, the notification "EMI due in 3 days" appeared, with the lender and amount hidden on the lock screen
  - "Mark paid" from the notification worked while the vault was locked
  - a red "Reminders are off" tile appears when notifications are denied
- **Undo** after swipe-to-pay.
- **The R8 release build**: autofill fills there too.

Not verified, so check these on your phone:

- **Autofill in Chrome.** The emulator has Chrome 124, which supports neither native third-party autofill nor compatibility mode. On your phone, update Chrome, turn on "Autofill using another service", restart Chrome, and try a login page.
- **The real 09:00 alarm firing overnight.** It was tested through the clock-change path, which runs the same code.
- **Restoring a backup and the recovery-code path on a second device.**
- **Whether Google Drive's document provider accepts repeated automatic rewrites.** "Back up now" in Settings is the fallback if it doesn't.

## Licenses

- Doto and Schibsted Grotesk fonts: SIL Open Font License 1.1 (`licenses/`).
- Brand marks: Simple Icons, CC0 1.0.
- BIP39 English word list: from the Bitcoin BIPs repository.
- Bouncy Castle: MIT-style license.
- AndroidX Credentials and Google Play services client libraries: Apache 2.0 and the Android SDK terms.
