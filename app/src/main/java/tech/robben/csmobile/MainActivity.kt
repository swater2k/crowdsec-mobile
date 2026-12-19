package tech.robben.csmobile

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import tech.robben.csmobile.notify.Notifier
import tech.robben.csmobile.ui.AppRoot
import tech.robben.csmobile.ui.DeepLink
import tech.robben.csmobile.ui.lock.LockScreen
import tech.robben.csmobile.ui.theme.CsTheme

/** FragmentActivity because the biometric prompt needs it. */
class MainActivity : FragmentActivity() {

    /** Where a tapped notification wants to go; consumed by the navigation. */
    private val deepLink = mutableStateOf<DeepLink?>(null)

    /** null = not decided yet (lock settings still loading). */
    private val locked = mutableStateOf<Boolean?>(null)
    private var backgroundSince = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) deepLink.value = parse(intent)
        val container = (application as CsApp).container

        if (savedInstanceState?.getBoolean(KEY_UNLOCKED) == true) {
            locked.value = false
        } else {
            lifecycleScope.launch { locked.value = container.store.lock().onOpen }
        }

        setContent {
            CsTheme {
                val isLocked = locked.value
                Box(Modifier.fillMaxSize()) {
                    // The app stays composed underneath, so unlocking returns to the same screen.
                    if (isLocked != null) {
                        AppRoot(
                            container = container,
                            deepLink = deepLink.value,
                            onDeepLinkHandled = { deepLink.value = null },
                        )
                    }
                    if (isLocked != false) {
                        // Opaque surface: hides the content and blocks touches.
                        Surface(Modifier.fillMaxSize()) {
                            if (isLocked == true) LockScreen(onUnlocked = { locked.value = false })
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Rotation etc. must not lock again.
        outState.putBoolean(KEY_UNLOCKED, locked.value == false)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) backgroundSince = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        val since = backgroundSince
        backgroundSince = 0L
        // Lock again after a while in the background (not for a quick PIN prompt or app switch).
        if (since > 0 && SystemClock.elapsedRealtime() - since > RELOCK_AFTER_MS && locked.value == false) {
            val container = (application as CsApp).container
            lifecycleScope.launch { if (container.store.lock().onOpen) locked.value = true }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parse(intent)?.let { deepLink.value = it }
    }

    private fun parse(intent: Intent?): DeepLink? {
        if (intent == null) return null
        val alertId = intent.getLongExtra(Notifier.EXTRA_ALERT_ID, -1)
        val profileId = intent.getStringExtra(Notifier.EXTRA_PROFILE_ID)
        return when {
            alertId >= 0 -> DeepLink.Alert(alertId, profileId)
            intent.getBooleanExtra(Notifier.EXTRA_OPEN_DECISIONS, false) -> DeepLink.Decisions(profileId)
            // Other notifications (daily summary, connection) only switch the profile.
            profileId != null -> DeepLink.Profile(profileId)
            else -> null
        }
    }

    private companion object {
        const val KEY_UNLOCKED = "unlocked"
        const val RELOCK_AFTER_MS = 60_000L
    }
}
