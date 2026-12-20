import com.android.build.api.artifact.SingleArtifact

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
        versionCode = 1
        versionName = "0.1.0"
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
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        // Bouncy Castle ships large data files for algorithms this app never uses (only Argon2id is used).
        resources.excludes += setOf("META-INF/**", "**/*.kotlin_builtins", "DebugProbesKt.bin", "org/bouncycastle/**")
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
    // Android's "import from another password manager" (Credential Exchange). Adds no permissions.
    implementation(libs.providerevents)
    implementation(libs.providerevents.play)

    testImplementation(libs.junit)
    // android.jar stubs org.json; the real one runs the JSON code in JVM unit tests.
    testImplementation(libs.org.json)
}

// The app must never be able to reach the network. Fail any build whose merged manifest asks for it,
// so a library cannot add the permission silently.
abstract class CheckNoInternet : DefaultTask() {
    @get:InputFile
    abstract val manifest: RegularFileProperty

    @TaskAction
    fun check() {
        val text = manifest.get().asFile.readText()
        if ("android.permission.INTERNET" in text) {
            throw GradleException("INTERNET permission is forbidden, but the merged manifest contains it: ${manifest.get().asFile}")
        }
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val check = tasks.register<CheckNoInternet>("check${name}NoInternet") {
            manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        }
        tasks.matching { it.name == "assemble$name" || it.name == "test${name}UnitTest" }.configureEach { dependsOn(check) }
    }
}
