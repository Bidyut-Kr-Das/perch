plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.local.vault"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "dev.local.perch"
        minSdk = 28
        targetSdk = 37
        versionCode = 5
        versionName = "0.5.1"
        manifestPlaceholders["label"] = "Perch"
        // The Library's server, https only. Empty until it is deployed: ./gradlew assembleRelease -PlibraryApi=https://...
        buildConfigField("String", "LIBRARY_API", "\"${providers.gradleProperty("libraryApi").getOrElse("")}\"")
        // Whom Google signs people in for: the web client of the server. Public, like in every app that has this button.
        buildConfigField("String", "GOOGLE_CLIENT_ID", "\"960752984963-hir1ak29ul9thj5h2nrcpihe806cdtvn.apps.googleusercontent.com\"")
        // Every phone has one of these two; the text reader would otherwise ship for emulators as well.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Release signing comes from the environment, so the keystore and its passwords never touch git.
    // Without VAULT_KEYSTORE (a plain local build) the release APK is left unsigned.
    val keystore = System.getenv("VAULT_KEYSTORE")
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("VAULT_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("VAULT_KEY_ALIAS")
            keyPassword = System.getenv("VAULT_KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
            // R8 full optimization: shrinks, obfuscates and removes unused code and resources.
            optimization {
                enable = true
            }
            proguardFiles("proguard-rules.pro")
        }
        // For trying things on a phone: as fast as a release, but the Library talks to the server on this PC, or to -PlibraryApi
        // (adb reverse tcp:8080 tcp:8080). Signed with the local debug key. A debug build scrolls far slower than the real app:
        // the same Vault had 15% late frames there and under 1% here. Judge speed only in this one.
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
        }
        // Both are their own app beside the real one, so testing never touches real data.
        for (name in listOf("preview", "debug")) getByName(name) {
            applicationIdSuffix = ".test"
            manifestPlaceholders["label"] = "Perch test"
            buildConfigField("String", "LIBRARY_API", "\"${providers.gradleProperty("libraryApi").getOrElse("http://localhost:8080")}\"")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        // Bouncy Castle ships large data files for algorithms this app never uses (only Argon2id is used).
        resources.excludes += setOf("META-INF/**", "**/*.kotlin_builtins", "DebugProbesKt.bin", "org/bouncycastle/**")
    }
    // Plain http is allowed only to this PC, and only in the two builds that talk to it.
    for (name in listOf("preview", "debug")) sourceSets.getByName(name) {
        manifest.srcFile("src/local/AndroidManifest.xml")
        res.directories.add("src/local/res")
    }
    // -Pspeed adds a screen with made-up data to measure scrolling with, see src/speed.
    if (providers.gradleProperty("speed").isPresent) for (name in listOf("preview", "debug")) sourceSets.getByName(name) {
        manifest.srcFile("src/speed/AndroidManifest.xml")
        kotlin.directories.add("src/speed/java")
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.bouncycastle.prov)
    // Scanning covers: the camera, and Google's on-device readers for text, barcodes and "where is the thing".
    // The text and barcode readers live in Google Play Services, which saves about 28 MB; "where is the thing" comes only bundled.
    implementation(libs.camera.camera2)
    implementation(libs.camera.view)
    implementation(libs.camera.mlkit.vision)
    implementation(libs.mlkit.text)
    implementation(libs.mlkit.barcode)
    implementation(libs.mlkit.objects)
    // Sign in with Google, for the Library.
    implementation(libs.credentials.play)
    implementation(libs.googleid)
    // Android's "import from another password manager" (Credential Exchange). Adds no permissions.
    implementation(libs.providerevents)
    implementation(libs.providerevents.play)

    testImplementation(libs.junit)
    // android.jar stubs org.json; the real one runs the JSON code in JVM unit tests.
    testImplementation(libs.org.json)
}
