package dev.local.vault.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import dev.local.vault.BuildConfig
import dev.local.vault.R
import dev.local.vault.library
import dev.local.vault.net.Refused
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException

/** Ties the Library to a Google account, so that the books are there again on a new phone. */
@Composable
fun GoogleTile(say: (String) -> Unit) {
    val act = LocalActivity.current!!
    val lib = act.library
    val p = LocalP.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    val email = lib.data.google

    /** What to tell the reader. */
    suspend fun signIn(): String {
        try {
            val nonce = withContext(Dispatchers.IO) { lib.signInNonce() } ?: return "Could not sign in. Try again."
            val ask = GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_CLIENT_ID).setNonce(nonce).build()
            val got = CredentialManager.create(act).getCredential(act, GetCredentialRequest.Builder().addCredentialOption(ask).build()).credential
            val token = GoogleIdTokenCredential.createFrom(got.data).idToken
            withContext(Dispatchers.IO) { lib.signIn(token) }
            return "Signed in"
        } catch (e: GetCredentialException) {
            return when (e) {
                is GetCredentialCancellationException -> "Not signed in"
                is NoCredentialException -> "Add a Google account to this phone first"
                else -> "Could not sign in. Try again."
            }
        } catch (e: Refused) {
            return when (e.code) {
                403 -> "Enter your access code in Library first"
                409 -> "These books belong to another Google account"
                else -> "Could not sign in. Try again."
            }
        } catch (e: IOException) {
            return "No connection to the Library"
        } catch (e: GoogleIdTokenParsingException) {
            return "Could not sign in. Try again."
        } catch (e: JSONException) {
            return "No connection to the Library"
        }
    }

    Tile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Your books", Modifier.weight(1f), weight = 600)
            InfoDot(info, "About signing in") { info = !info }
        }
        if (info) {
            Gap(8)
            T("Signing in brings your books back on a new phone. Passwords, loans and spending are not part of it.", size = 14.sp, color = p.muted)
        }
        if (email.isNotEmpty()) { Gap(4); T(email, size = 14.sp, color = p.muted) }
        if (email.isEmpty()) {
            Gap(16)
            Button(if (busy) "Signing in" else "Sign in with Google", Modifier.fillMaxWidth(), enabled = !busy, icon = R.drawable.ic_google) {
                busy = true
                scope.launch { try { say(signIn()) } finally { busy = false } }
            }
        }
    }
}
