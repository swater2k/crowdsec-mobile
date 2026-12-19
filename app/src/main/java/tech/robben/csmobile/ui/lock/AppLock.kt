package tech.robben.csmobile.ui.lock

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import tech.robben.csmobile.CsApp
import tech.robben.csmobile.R
import kotlin.coroutines.resume

/** Fingerprint/face, with the device PIN/pattern as fallback. */
object AppLock {

    private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    /** False when the device has neither biometrics nor a screen lock set up. */
    fun isAvailable(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    /** Shows the system prompt; true when the user authenticated. */
    suspend fun authenticate(activity: FragmentActivity, title: String): Boolean =
        suspendCancellableCoroutine { cont ->
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (cont.isActive) cont.resume(false)
                    }
                    // onAuthenticationFailed: a single wrong finger – the prompt stays open.
                },
            )
            // With DEVICE_CREDENTIAL allowed there must be no negative button.
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build()
            prompt.authenticate(info)
            cont.invokeOnCancellation { prompt.cancelAuthentication() }
        }
}

fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * Asks for authentication before a change (ban, unban, delete, profile edit) when the
 * user enabled "lock before changes". Without the setting it allows right away.
 */
class ActionGuard(private val context: Context) {
    suspend fun allow(): Boolean {
        val container = (context.applicationContext as CsApp).container
        if (!container.store.lock().beforeChanges) return true
        if (!AppLock.isAvailable(context)) return true
        val activity = context.findActivity() as? FragmentActivity ?: return false
        return AppLock.authenticate(activity, context.getString(R.string.lock_confirm_title))
    }
}

@Composable
fun rememberActionGuard(): ActionGuard {
    val context = LocalContext.current
    return remember(context) { ActionGuard(context) }
}

/** Shown instead of the app while it is locked; asks right away. */
@Composable
fun LockScreen(onUnlocked: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.lock_title)

    fun unlock() {
        val activity = context.findActivity() as? FragmentActivity ?: return
        // Without biometrics or screen lock the lock can't work – don't lock the user out.
        if (!AppLock.isAvailable(context)) {
            onUnlocked()
            return
        }
        scope.launch { if (AppLock.authenticate(activity, title)) onUnlocked() }
    }

    LaunchedEffect(Unit) { unlock() }

    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Button(onClick = ::unlock) { Text(stringResource(R.string.lock_unlock)) }
    }
}
