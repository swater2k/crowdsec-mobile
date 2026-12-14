package tech.robben.csmobile

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import tech.robben.csmobile.notify.Notifier
import tech.robben.csmobile.ui.AppRoot
import tech.robben.csmobile.ui.DeepLink
import tech.robben.csmobile.ui.theme.CsTheme

class MainActivity : ComponentActivity() {

    /** Where a tapped notification wants to go; consumed by the navigation. */
    private val deepLink = mutableStateOf<DeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) deepLink.value = parse(intent)
        val container = (application as CsApp).container
        setContent {
            CsTheme {
                AppRoot(
                    container = container,
                    deepLink = deepLink.value,
                    onDeepLinkHandled = { deepLink.value = null },
                )
            }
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
}
