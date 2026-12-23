<div align="center">

<img src="docs/logo.svg" alt="Perch logo: two amber owl eyes above a branch" width="120">

# Perch

**Your passwords, your money and your books. One quiet Android app.**

[![Kotlin, Android Studio, Gradle, Go, PostgreSQL, Vercel, GitHub Actions](https://skillicons.dev/icons?i=kotlin,androidstudio,gradle,go,postgres,vercel,githubactions)](https://skillicons.dev)

[![Release](https://img.shields.io/github/v/release/Bidyut-Kr-Das/perch?style=for-the-badge&color=F5B544&labelColor=151515)](https://github.com/Bidyut-Kr-Das/perch/releases/latest)
[![CI](https://img.shields.io/github/actions/workflow/status/Bidyut-Kr-Das/perch/ci.yml?branch=main&style=for-the-badge&label=CI&labelColor=151515)](https://github.com/Bidyut-Kr-Das/perch/actions/workflows/ci.yml)
![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white&labelColor=151515)
![Jetpack Compose](https://img.shields.io/badge/Jetpack-Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white&labelColor=151515)
![Ads: none](https://img.shields.io/badge/ads-none-FF4433?style=for-the-badge&labelColor=151515)

<img src="docs/screens.png" alt="Four Perch screens: Vault with app logos, Track with monthly spending, the book scanner, and the Library with covers" width="100%">

<sub>Design preview with sample data</sub>

</div>

## What is inside

| | Section | What it does |
|:---:|:---|:---|
| ![Vault](https://img.shields.io/badge/Vault-FF4433?style=for-the-badge) | **Passwords** | Fills your logins in apps and websites. Opens with your fingerprint. |
| ![Track](https://img.shields.io/badge/Track-3DDC84?style=for-the-badge) | **Money** | EMIs, metro card, passes and spending. Reminds you before a payment is due. |
| ![Library](https://img.shields.io/badge/Library-F5B544?style=for-the-badge) | **Books** | Point the camera at a book and it is on your shelf. Works offline too. |

## Your data stays yours

Only the Library goes online. A test stops the build if password code could ever reach the internet.

```mermaid
flowchart LR
    subgraph phone["Your phone"]
        V["Vault"]
        T["Track"]
        L["Library"]
    end
    V --> B["Encrypted backup file<br>you choose where"]
    T --> B
    L <--> S["Perch server"]
    S <--> D[("Your shelf")]

    classDef red fill:#FF4433,stroke:#FF4433,color:#ffffff
    classDef green fill:#3DDC84,stroke:#3DDC84,color:#000000
    classDef amber fill:#F5B544,stroke:#F5B544,color:#000000
    classDef dark fill:#1F1F1F,stroke:#8A8A8A,color:#F2F2F2
    class V red
    class T green
    class L,S,D amber
    class B dark
```

## How a book is found

Every cover looks different, so Perch does not trust one method. It moves to the next step until it finds the book.

```mermaid
flowchart LR
    P["Camera or<br>gallery photo"] --> A{"Barcode?"}
    A -- yes --> F["Your book"]
    A -- no --> O{"Seen it<br>before?"}
    O -- yes --> F
    O -- no --> W{"Search the<br>cover words"}
    W -- found --> F
    W -- not sure --> G{"Gemini looks<br>at the photo"}
    G -- found --> F
    G -- not found --> M["Search by title"]

    classDef start fill:#4285F4,stroke:#4285F4,color:#ffffff
    classDef step fill:#1F1F1F,stroke:#F5B544,color:#F2F2F2
    classDef ai fill:#7F52FF,stroke:#7F52FF,color:#ffffff
    classDef done fill:#3DDC84,stroke:#3DDC84,color:#000000
    class P start
    class A,O,W step
    class G ai
    class F done
    class M step
```

The words are searched in Open Library and Google Books at the same time. Photos sent to Gemini's free plan may be used by Google to improve its products.

## Get started

1. Download the APK from [**Releases**](https://github.com/Bidyut-Kr-Das/perch/releases/latest) and install it.
2. Choose a master password. Nobody can reset it, so write it down.
3. Write down the 24 recovery words and keep them somewhere safe.
4. Turn on fingerprint and autofill.
5. For the Library, enter the access code you were given.

## Project

| Folder | What | Made with |
|:---|:---|:---|
| [`android/`](android) | The app | ![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=flat-square&logo=kotlin&logoColor=white) ![Compose](https://img.shields.io/badge/Compose-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white) |
| [`backend/`](backend) | The Library's server | ![Go](https://img.shields.io/badge/Go-00ADD8?style=flat-square&logo=go&logoColor=white) ![PostgreSQL](https://img.shields.io/badge/PostgreSQL-4169E1?style=flat-square&logo=postgresql&logoColor=white) ![Vercel](https://img.shields.io/badge/Vercel-000000?style=flat-square&logo=vercel&logoColor=white) |

```bash
cd android && ./gradlew assembleDebug   # build the app
cd backend && go run .                  # run the server
```

**More:** [Build and release](docs/build.md) | [Security](docs/security.md) | [Server](backend/README.md)
