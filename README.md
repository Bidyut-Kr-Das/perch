<div align="center">

<p><img src="docs/images/hero.png" alt="Perch. Passwords, money and books. One quiet Android app." width="100%"></p>

[![Kotlin, Android Studio, Gradle, Go, PostgreSQL, Vercel, GitHub Actions](https://skillicons.dev/icons?i=kotlin,androidstudio,gradle,go,postgres,vercel,githubactions)](https://skillicons.dev)

[![Release](https://img.shields.io/github/v/release/Bidyut-Kr-Das/perch?style=for-the-badge&color=F5B544&labelColor=151515)](https://github.com/Bidyut-Kr-Das/perch/releases/latest)
[![CI](https://img.shields.io/github/actions/workflow/status/Bidyut-Kr-Das/perch/ci.yml?branch=main&style=for-the-badge&label=CI&labelColor=151515)](https://github.com/Bidyut-Kr-Das/perch/actions/workflows/ci.yml)
![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white&labelColor=151515)

</div>

<p><img src="docs/images/card-vault.png" alt="Vault: fills your passwords in apps and websites. Opens with your fingerprint. Never goes online." width="100%"></p>

<p><img src="docs/images/card-track.png" alt="Track: EMIs, metro card, passes and what you spent this month. Reminds you before a payment is due." width="100%"></p>

<p><img src="docs/images/card-library.png" alt="Library: point the camera at a book and add it to your wooden bookcase. Read a little every day and keep your streak. Works offline too." width="100%"></p>

<div align="center"><sub>Design previews with sample data</sub></div>

## Your data stays yours

Only the Library goes online.

<p><img src="docs/images/privacy.png" alt="Vault and Track stay offline and go only into an encrypted backup, saved where you choose. The Library talks to the Perch server for your shelf and book search." width="100%"></p>

## How a book is found

Every cover is different, so Perch tries five ways and stops at the first match.

<p><img src="docs/images/find.png" alt="Scan a book or pick photos. Perch tries, in order: the barcode, books somebody added before, the words on the cover in Open Library and Google Books, Gemini looking at the photo, and you typing the title. A match goes to your shelf." width="100%"></p>

Google may use photos sent to Gemini's free plan to improve its products.

## Get started

1. Install the APK from [**Releases**](https://github.com/Bidyut-Kr-Das/perch/releases/latest).
2. Choose a master password and write it down. Nobody can reset it.
3. Write down the 24 recovery words and keep them somewhere safe.
4. In Settings, choose where the backup goes, then turn on fingerprint and autofill.
5. For the Library, enter the access code you were given. Sign in with Google in Settings to get your books back on a new phone.

## Build it

```bash
cd android && ./gradlew assembleDebug   # the app
cd backend && go run .                  # the Library's server
```

**More:** [Build and release](docs/build.md) | [Security](docs/security.md) | [Server](backend/README.md)
