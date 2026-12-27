package dev.local.vault

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.Display
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.local.vault.ui.App
import javax.crypto.Cipher

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        secureWindow()
        fullRate()
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContent { App() }
    }
}

/**
 * No screenshots, no screen recording, blank thumbnail in recents, and no autofill inside Vault itself.
 * Debug builds skip it so screens can be captured while developing; release builds always set it.
 */
fun Activity.secureWindow() {
    if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    // Never let any autofill service (Google's or another) see or save what is typed here, like the master password.
    window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
}

/** Some phones (vivo) show an app at 60 frames a second on a 120 Hz screen unless it asks. A battery saver still has the last word. */
fun Activity.fullRate() {
    val screen = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return
    window.attributes = window.attributes.apply { preferredRefreshRate = screen.supportedModes.maxOf { it.refreshRate } }
}

/** True when a strong fingerprint (class 3 biometric) is enrolled and usable. */
fun Activity.canUseBiometric(): Boolean = if (Build.VERSION.SDK_INT >= 30) {
    getSystemService(BiometricManager::class.java).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
} else if (Build.VERSION.SDK_INT == 29) {
    @Suppress("DEPRECATION")
    getSystemService(BiometricManager::class.java)?.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
} else {
    // Android 9 has no BiometricManager: offer it when there is a sensor; the prompt itself reports "none enrolled".
    packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
}

/** Shows the system fingerprint prompt bound to [cipher]; the cipher only works after a real match. */
fun Activity.authenticate(cipher: Cipher, title: String, onOk: (Cipher) -> Unit, onCancel: () -> Unit = {}) {
    val b = BiometricPrompt.Builder(this)
        .setTitle(title)
        .setNegativeButton("Use password", mainExecutor) { _, _ -> onCancel() }
    if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    b.build().authenticate(BiometricPrompt.CryptoObject(cipher), CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) {
            r.cryptoObject?.cipher?.let(onOk) ?: onCancel()
        }
        override fun onAuthenticationError(code: Int, msg: CharSequence) = onCancel()
    })
}
