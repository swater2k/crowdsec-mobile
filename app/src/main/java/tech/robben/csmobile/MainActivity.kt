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

/** The biometric prompt needs a FragmentActivity. */
class MainActivity : FragmentActivity() {

    private val deepLink = mutableStateOf<DeepLink?>(null)

    /** Null while the app loads the lock settings. */
    private val locked = mutableStateOf<Boolean?>(null)
    private var lockOnOpen = false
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
        lifecycleScope.launch { container.store.lockSettings.collect { lockOnOpen = it.onOpen } }

        setContent {
            CsTheme {
                val isLocked = locked.value
                Box(Modifier.fillMaxSize()) {
                    // The app stays in the composition, so the same screen is there after the user unlocks it.
                    if (isLocked != null) {
                        AppRoot(
                            container = container,
                            deepLink = deepLink.value,
                            onDeepLinkHandled = { deepLink.value = null },
                        )
                    }
                    if (isLocked != false) {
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
        // Only a rotation keeps the app unlocked. If Android stops the process, the user must unlock the app again.
        outState.putBoolean(KEY_UNLOCKED, locked.value == false && isChangingConfigurations)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) backgroundSince = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        val since = backgroundSince
        backgroundSince = 0L
        if (lockOnOpen && since > 0 && SystemClock.elapsedRealtime() - since > RELOCK_AFTER_MS) locked.value = true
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
            profileId != null -> DeepLink.Profile(profileId)
            else -> null
        }
    }

    private companion object {
        const val KEY_UNLOCKED = "unlocked"
        const val RELOCK_AFTER_MS = 60_000L
    }
}
