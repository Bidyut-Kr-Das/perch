# Vault: personal password manager and EMI tracker for Android

Design document, 2026-12-16. Status: built. The owner asked for it to be completed overnight without reading this document; sections 11 and 13 record the calls Claude made, for the owner to review.

## 1. Intent

The owner does not trust third-party password managers and wants one they built and can audit themselves. It runs on Android and is shared as a sideloaded APK with family and friends. It has two jobs:

1. **Password vault**: stores logins and fills them in other apps and in the browser through the system autofill, so the owner never has to open the app to look a password up.
2. **EMI tracker**: knows the few loans the owner is paying (Axis Bank and others), reminds three days before each EMI, and lets them mark it paid. Lenders do not send reliable texts or emails, so the app cannot learn loans from messages. It needs a fast, form-free way to type them in once.

The owner cares most about two things: tight security they can verify, and a UI that feels excellent to use, with spring motion, no clutter and a distinctive look.

## 2. Goals, non-goals, anti-goals

**Goals**
- Suggest saved logins inline while the user logs in to any app or to a site in Chrome, and offer to save new or changed logins.
- Fully offline. The app holds no `INTERNET` permission.
- Encrypted backup to the user's own Google Drive, restorable on a new phone with the master password.
- Add a loan by typing one guided line, never a form.
- Remind 3 days before each EMI, and again on the due day if it is not marked paid. Mark paid from the notification.
- Bento visual design (section 8), dark by default with a light variant.

**Non-goals (v1)**
- Sharing items between people. Each person has a separate vault on their own phone.
- Multi-device sync, accounts or any server.
- Play Store distribution, store policies or terms and conditions.
- Reading SMS or email, and voice input (the owner rejected both as unreliable).
- TOTP / 2FA codes, passkeys, credit cards, secure notes, iOS, desktop.

**Anti-goals** (failures even if everything else works)
- Any network access from the app, including analytics, crash reporting or fetching logos.
- A crowded UI. The owner rejected three earlier designs as congested or as having poor font-to-screen proportions.
- Typing a password, or anything else entered in the app, into the keyboard's learned-words dictionary.
- Passwords readable without fingerprint or master password.

## 3. Constraints

- Platform: Android only, Kotlin with Jetpack Compose. minSdk 28 (needed for BiometricPrompt). Inline keyboard suggestions are only available on API 30+, so devices on 28 and 29 get the dropdown style of suggestion instead.
- Distribution: a signed release APK built with the owner's own signing key. Updates are installed by sideloading an APK signed with that same key.
- Users: the owner, family and friends, each with a few hundred logins at most and a handful of loans. Currency is INR.
- The owner pushes all code to GitHub themselves. Builders never push.

## 4. Approaches considered

| Approach | Trade-off | Verdict |
|---|---|---|
| **Native Kotlin + Jetpack Compose** | Autofill service, Keystore and BiometricPrompt are first-class. Compose springs carry over the motion from the mockups. Small APK, no runtime. | **Chosen** by the owner |
| Flutter | Can draw the design, but the AutofillService must still be native Kotlin. That means two codebases, a bigger APK, and secrets crossing a platform channel. | Rejected |
| React Native / Capacitor | Adds a JS runtime inside a password manager (more attack surface, slower), and autofill is still native. | Rejected |

## 5. Security architecture

### 5.1 Threat model
- **Protects against**: a lost or stolen phone; someone holding the unlocked phone (they can see loans but not passwords); Google or anyone with access to the Drive backup; offline brute force of the backup; phishing apps or sites asking for another site's password; shoulder-surfing via screenshots, recents thumbnails and keyboard learning.
- **Does not protect against**: a rooted or compromised phone, or malware with accessibility control while the vault is unlocked. These are out of scope and stated in the app's About screen.

### 5.2 Keys
- **Vault key (VK)**: random 256-bit key, created at setup. It encrypts all password data and the backup.
- **Password-wrapped VK**: master password → Argon2id → 256-bit KEK, which wraps VK with AES-256-GCM. The Argon2id salt and parameters are stored next to the wrapped VK. Starting parameters: memory 64 MiB, iterations 3, parallelism 1, tuned at setup so derivation takes about 0.5–1 s on the device, never below these minimums. This wrap goes into the backup.
- **Biometric-wrapped VK**: an Android Keystore AES-256-GCM key with user authentication required (BIOMETRIC_STRONG; see 11.3), invalidated when a new fingerprint is enrolled, and StrongBox-backed when the hardware has it. It wraps VK for everyday unlock. If it is invalidated, the app falls back to the master password and re-wraps.
- **Loans key (LK)**: a Keystore AES-256-GCM key without user authentication, so reminders and the notification "Mark paid" action work while locked and after a reboot. This is the deliberate two-tier design the owner approved: loans are readable on an unlocked phone, passwords never are.

### 5.3 Storage
- **Vault file**: the whole vault (entries plus metadata) is serialized and encrypted as one AES-256-GCM blob under VK, with a fresh nonce on every write. It is written atomically (temp file, then rename) in app-private storage. At a few hundred entries this is kilobytes, so there is no database and no SQLCipher.
- **Loans file**: the same approach, under LK.
- Every format carries a version byte, so the schema can migrate later.
- Decrypted data lives only in memory while unlocked. Locking drops references and zero-fills the byte and char arrays the app controls. This is best effort on the JVM.

### 5.4 App hardening
- No `INTERNET` permission. A build check fails if the merged manifest contains it, so a library cannot add it silently.
- No analytics, crash-reporting or ad SDKs. Keep dependencies to AndroidX, Compose, Kotlin serialization, and one Argon2 implementation.
- `FLAG_SECURE` on all windows: no screenshots, and a blank thumbnail in recents.
- Every text field sets `IME_FLAG_NO_PERSONALIZED_LEARNING`. Password fields use password input types and suggestions off.
- Copying a password marks the clip as sensitive (`ClipDescription.EXTRA_IS_SENSITIVE` on API 33+) and clears the clipboard after 30 s.
- Auto-lock when the screen turns off, and after 60 s in the background (configurable).
- Five wrong master passwords in a row add an escalating delay before the next attempt.
- Backups are off (`allowBackup=false`, data extraction rules exclude everything). Only the app's own encrypted backup leaves the phone.

## 6. Autofill

- The app implements `AutofillService` and asks the user, during onboarding, to set it as the system autofill service (`Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE`).
- Onboarding also tells the user to enable Chrome's setting for autofill using another service. Recent Chrome versions do not hand websites to third-party autofill services without it.
- **Field detection**: `autofillHints` first, then input type and view id or hint heuristics, to find the username and password fields. Requests are keyed by the app's package name, or by `webDomain` when the request comes from a browser.
- **Locked vault**: the service returns a single "Unlock Vault" dataset with an authentication intent. The user authenticates with the fingerprint, and the matching datasets are then returned.
- **Matching (anti-phishing)**:
  - Websites match on the registrable domain (eTLD+1): `accounts.google.com` matches a google.com entry, `google.com.evil.io` does not.
  - Apps match on package name plus signing-certificate SHA-256. The certificate is recorded when the login is first saved from or linked to that app, so a repackaged clone with the same package name gets nothing.
  - Nothing outside these rules is ever suggested automatically. The user can still search and pick manually, which links the app to that entry after confirmation.
- **Save**: `onSaveRequest` handles the system "Save to Vault?" prompt for new logins and changed passwords. An update asks for confirmation before overwriting.
- **Inline suggestions** (API 30+) appear in the keyboard's suggestion strip, styled with the entry's logo and username.
- **Password generator**: when the focused field is a new-password field, one dataset offers "Use strong password" (20 characters, all character classes, adjustable later in the editor).

## 7. Loans

### 7.1 Data
Each loan has these fields:
- id
- lender
- kind: car, home, personal, education, gold, other
- EMI amount, as a long in paise
- due day of month, 1–31. If a month is shorter than the due day, the EMI falls on that month's last day.
- end: either an end month (YearMonth) or a count of remaining EMIs. One converts to the other at input.
- the set of months marked paid
- created-at

### 7.2 Guided one-line input (no forms)
One text line with chips, as agreed:
- The user types in any order. The app recognises tokens and turns each into a chip:
  - lender, from a built-in list of Indian banks and NBFCs, otherwise free text
  - kind word
  - amount: `25k`, `25,000`, `2.5L`, `2.5 lakh`, `25000`
  - due day: `5`, `5th`, `on 5`
  - end: `mar 2029`, `03/29`, `18 left`
- A suggestion row above the keyboard shows the next missing slot, for example "due every month on…" or "EMI amount". It also offers lender completions as tappable chips. The keyboard's own suggestions are disabled for this field.
- When the next slot is numeric, the keyboard switches to a number pad automatically, and back to letters afterwards.
- Tapping a chip edits it in place. Missing slots appear as faint "ends ?" style chips.
- A live summary reads, for example, "27 EMIs left · next 5 Jan · reminder 2 Jan". "Add loan" is enabled only when all four slots are filled.
- Editing works the same way: open a loan, type "now 11800" or "closed".
- Parsing is plain on-device rules. There is no ML and no network.

### 7.3 Reminders
- Each morning at 09:00 local time, a daily check posts:
  - "due in 3 days" notifications, as agreed with the owner
  - a due-day reminder for any EMI due today and not yet marked paid
- The daily check uses inexact `AlarmManager.setAndAllowWhileIdle`. Alarms are re-armed on boot, on app update and on time-zone change. A few minutes of delay is acceptable, so there is no exact-alarm permission.
- Notifications use `VISIBILITY_PRIVATE`. The public version reads "EMI due in 3 days"; lender and amount appear only once the phone is unlocked.
- The notification action "Mark paid" writes to the loans file through a receiver, with no unlock needed. "Paid" then shows on the home tile.
- A loan that passes its due day unpaid shows as overdue, in red, until it is marked paid.
- The app asks for notification permission (`POST_NOTIFICATIONS`, API 33+) when the first loan is added, not at install.

## 8. UI and UX

### 8.1 Visual direction (chosen by the owner from mockups)
"Bento tiles" from the brainstorm mockup `.superpowers/brainstorm/677-1797440024/content/inspirations-4.html` (option 2).

| Token | Value | Use |
|---|---|---|
| bg | `#000000` | screen background (true black, good for OLED) |
| tile | `#151515` | tiles |
| tile-raised | `#1F1F1F` | pressed tiles, sheets, nav pill |
| fg | `#F2F2F2` | primary text, active nav |
| muted | `#8A8A8A` | secondary text |
| red | `#FF4433` | the only accent: due soon, overdue, destructive |

- **Typefaces** (both SIL OFL, bundled in `res/font`):
  - **Doto** (dot-matrix): large numbers only, meaning amounts, day counts, totals and counts. This is the signature element.
  - **Schibsted Grotesk**: all other text.
- **Shape and space**: tile radius 26 dp, inner elements 11–12 dp. Grid gap 8 dp, screen side padding 14 dp. Text sizes follow a real phone, not the mockup: body 16 sp, secondary 14 sp, screen title 30 sp, Doto hero 64–68 sp. The owner flagged the earlier proportions as too big, so check sizes on a real device.
- **Colour**: logos are the only other colour. Light theme: same structure on a `#F2F2F2` background with white tiles. It follows the system setting, with a switch in Settings.

### 8.2 Logos (offline)
Logos come from three sources, in order:
1. **The installed app's own icon**, via PackageManager, for logins tied to an app. Needs `QUERY_ALL_PACKAGES`, which is fine for a sideloaded app.
2. **A bundled subset of Simple Icons** (CC0), as vector drawables, matched by domain.
3. **A lettermark tile** in a stored brand colour, otherwise.

Indian bank marks that Simple Icons lacks (SBI and others) ship as lettermarks with their brand colours. Logos are never fetched from the network.

### 8.3 Motion
- Compose springs throughout. The default is critically damped: `dampingRatio = 1f`, stiffness about 400. Gesture-released motion uses `dampingRatio ≈ 0.8`, and the gesture velocity hands off into the spring.
- Tiles press to scale 0.97 on touch-down.
- Swipe-to-mark-paid on the next-EMI tile uses velocity projection, rubber-banding at the edges and a haptic tick on commit.
- Sheets can be dragged and flicked closed.
- Respect the system "remove animations" setting.

### 8.4 Screens
1. **Home** (bento grid):
   - a large next-EMI tile (logo, lender, Doto amount, red "3 days" pulse, swipe right to mark paid)
   - "This month" total
   - "Loans end" (the last loan's end year)
   - a Vault tile (stack of recent logos, Doto login count, lock state)
   - a Backup tile, which turns red when a backup is overdue or failed

   A floating pill nav switches between Home, Vault and Loans.
2. **Vault**:
   - search field on top, focused on open
   - grid of logo tiles, 4 per row, recent first
   - tapping a tile opens a sheet with username, password (hold to reveal, tap to copy), website or app, and edit
   - adding manually uses the same single-line idea: "netflix me@gmail.com ••••". Generate is one tap.
3. **Loans**: one tile per loan with EMIs left, end month, progress, and paid or overdue state. Long-press to edit through the guided line.
4. **Add sheet**: the guided input from 7.2, opened from the nav pill's "+".
5. **Settings**: backup (location, last backup, back up now, restore), change master password, auto-lock time, theme, about and threat model.
6. **Onboarding**, as a short sequence:
   - create master password (typed twice), with a plain warning that it cannot be recovered and should be written down on paper
   - enable fingerprint
   - set as autofill service, plus the Chrome setting
   - choose the backup file location on Drive

## 9. Backup and restore

- **Format**: one file, `vault-backup.vbk`. It holds:
  - a header: magic, version, Argon2id salt and parameters, password-wrapped VK
  - the AES-256-GCM blob under VK, which contains both the vault and the loans
- **Location**: picked once with the system file picker (`ACTION_CREATE_DOCUMENT`); the user chooses Google Drive. The app keeps persistable URI permission. The Drive app does the uploading, so the app needs no network access and no Google sign-in.
- **When**: about 10 s after any change, and at least daily. A failure (for example, permission revoked) shows on the Backup tile and in Settings, with "Back up now" offering the picker again.
- **Restore**: from onboarding or Settings, pick the file (`ACTION_OPEN_DOCUMENT`), enter the master password, and the app imports it, replacing the local vault after confirmation. Loans are re-encrypted under the new phone's LK.
- **Risk to verify first**: whether Google Drive's document provider reliably accepts repeated rewrites through a persisted URI. If it doesn't, the fallback is a manual "Back up now" that opens the picker each time, with the Backup tile nudging when the last backup is more than 7 days old.

## 10. Testing

- **Unit tests**:
  - crypto: round-trip; tamper of ciphertext, header or nonce fails; wrong password fails; Argon2 parameters persisted
  - backup encode and decode across versions
  - loan line parser: amount formats, orders, ambiguity
  - due-date maths: the 31st in February, last EMI month, paid sets
  - domain matching (eTLD+1 and the evil-suffix cases)
- **Build check**: no `INTERNET` permission in the merged manifest.
- **Manual device checklist**:
  - autofill in Chrome and 3 apps (locked and unlocked)
  - save prompt
  - phishing-clone package rejected
  - reminders after reboot
  - Mark paid from the lock screen
  - backup to Drive and restore on a second device or emulator
  - `FLAG_SECURE`
  - clipboard clear

## 11. Resolved after the builder check

The owner handed these over ("complete it as approved") without answering the two open questions. The calls below are Claude's, marked as such, so the owner can check them.

1. **Recovery (Claude's call, following its own recommendation (b))**: at setup the app shows a recovery code: 24 words from a bundled word list, which is 256 bits. The code derives (via HKDF, since it is already high-entropy) a second KEK that also wraps VK. Both the password wrap and the recovery wrap go into the backup header. Restore accepts either. Showing the code requires the user to tick "I wrote it down"; a family member can skip printing it, but the wrap still exists. Changing the master password does not change the recovery code.
2. **Import (Claude's call)**: import a Google Password Manager / Chrome CSV export (`name,url,username,password,note`) from Settings, through the system file picker. The app reminds the user to delete the CSV afterwards, because it is plaintext.
3. **Unlock**: the Keystore VK-wrap key is BIOMETRIC_STRONG only (CryptoObject), with no device-credential mode. The "or device credential" in 5.2 is dropped. If a new fingerprint invalidates the key, the next unlock asks for the master password once and re-wraps VK under a fresh key.
4. **Loans key and boot**: there is no Direct Boot support. Loans live in normal (credential-encrypted) storage, and reminders resume after the first unlock following a reboot (`BOOT_COMPLETED` fires then).
5. **Backup while locked**: the backup is written only while the vault is unlocked, because VK is needed. A "Mark paid" from a notification marks the backup dirty, and the next unlock writes it.
6. **Restore**: always a full replace. The confirm dialog shows the backup's date next to the local vault's last change.
7. **Backup fallback**: built from the start. "Back up now" always works through the picker. Automatic rewrites go through the persisted URI, and failures surface on the Backup tile.
8. **Browsers**: any browser that sends `webDomain` works, verified on Chrome. A browser request with no `webDomain` fails closed: there is no automatic suggestion, only "Search vault" with a confirmation before linking.
9. **App certificates**: an entry can hold several app links (package plus certificate SHA-256 set). A certificate it doesn't know triggers a re-link confirmation, never a silent fill.
10. **Login data model**: id, title, username, password, a list of URLs, a list of app links, a note, created/updated timestamps, and last-used timestamp. No folders or custom fields.
11. **Locale**: English only.
12. **Argon2 floor**: 64 MiB / t=3 is the floor, also on 2 GB phones. The tuning only raises iterations.
13. **Release**: the owner holds the signing key. `versionCode` increases with every release. GitHub Actions runs tests and `assembleRelease` with R8 full optimization and resource shrinking. Signed release builds happen only on tags, with the keystore from repo secrets, following the pattern of the owner's other app (`day-owl`).

## 12. Deviations in the build (Claude's calls, for review)

- **Login entry** is a short three-field sheet (website, username, password, plus Generate), not a single line. The owner said logins are fine to type. Loans keep the one-line input.
- **Loan edits** reopen the same one-line input pre-filled; there are no shortcut words like "now 11800" or "closed". Delete is a button.
- **Autofill suggestions** use the standard dropdown below the field on every Android version. Inline keyboard-strip suggestions (API 30+) were not built, because they need the androidx.autofill library.
- **No browser compatibility-mode list.** Current Chrome (with "Autofill using another service" on) and Firefox talk to autofill services natively; forcing compatibility mode could interfere.
- **Pages that are not https** are never filled automatically, and the site is taken from the field's own frame (iframe protection), from the security review.
- **Backup** rewrites one file picked with the system picker; a failed write is detected by reading it back, but the previous copy in that file can be damaged (see README).

## 13. Decisions left to the builder
- Argon2id implementation (for example Bouncy Castle's `Argon2BytesGenerator` or a small JNI library), provided it can be verified against reference test vectors.
- Serialization format inside the encrypted blobs (kotlinx.serialization with CBOR or JSON is fine).
- Package structure, navigation library and DI (keep it minimal; manual DI is fine at this size).
- Exact Simple Icons subset, and the bank lettermark colours.
- Exact spring stiffness values, within the guidance in 8.3.
