# How Perch protects your data

| Thing | Protection |
|---|---|
| Passwords at rest | AES-256-GCM under a random vault key. The vault key is wrapped three ways: by the master password (Argon2id, 64 MiB, at least 3 passes, tuned per device), by the recovery code (HKDF), and by a hardware Keystore key that needs a fresh strong fingerprint match, which a new fingerprint enrollment invalidates. |
| Track (loans, cards, spending log) | AES-256-GCM under a hardware Keystore key with no user auth, so reminders and notification buttons work while locked. Readable on an unlocked phone, by design. |
| Backup file | Same format as the vault: the header is authenticated by the body's GCM tag, and invalid Argon2 parameters are rejected before any work is done. |
| Network | Only the Library uses it. A unit test fails if code that handles passwords could reach the network. Google's on-device text reader may send its own usage statistics, never the picture or text. Photos of covers whose text is not enough go through the server to Google's Gemini; the server does not keep them. Signing in with Google is optional and for the Library only: the server checks Google's signed token, accepts it only together with this phone's own key, and keeps the account's id and email address. |
| Screen | `FLAG_SECURE` in release builds: no screenshots, blank in recents. Every Vault window is excluded from autofill, so no other autofill service sees the master password. |
| Keyboard | Every field sets `IME_FLAG_NO_PERSONALIZED_LEARNING` (Gboard shows its incognito icon), with autocorrect off. |
| Clipboard | Copies are marked sensitive and cleared after 30 s. |
| Phishing | Websites match by registrable domain only (`google.com.evil.io` never gets a google.com login; `alice.github.io` and `mallory.github.io` are different sites). The site comes from the login field itself, so a field in a cross-origin iframe gets the iframe's domain, not the page's. Pages that are not https get nothing filled automatically. Apps match by package plus signing-certificate SHA-256, recorded when you link the app. Browsers are never linked as apps. |
| Lock | Locks when the screen turns off, and after 60 s (configurable) away from the app. After 5 wrong passwords, waits grow from 30 s up to 1 h. Changing the master password needs the current one. |
| Android backup | `allowBackup=false`, and data extraction rules exclude everything. |

Not protected: a rooted or malware-infected phone while the vault is unlocked.

Known limit: Android's file picker gives one file, and rewriting it empties the file first. If a backup write fails midway (for example the Drive app crashes), the previous backup in that file is damaged. Vault reads the file back after every write and shows "Needs attention" if it doesn't match. Use "Back up now" in Settings to rewrite it.
