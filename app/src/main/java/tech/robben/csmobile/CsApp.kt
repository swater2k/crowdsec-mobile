package tech.robben.csmobile

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import tech.robben.csmobile.data.CtiRepository
import tech.robben.csmobile.data.ProfileManager
import tech.robben.csmobile.data.MetricsClient
import tech.robben.csmobile.data.SecureStore
import tech.robben.csmobile.notify.NotificationScheduler
import tech.robben.csmobile.notify.NotificationStore
import tech.robben.csmobile.notify.Notifier
import tech.robben.csmobile.widget.WidgetRepository
import tech.robben.csmobile.widget.WidgetScheduler

/** Minimal manual DI – enough for an app of this size. */
class AppContainer(val context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = SecureStore(context)
    val profiles = ProfileManager(context, store)
    val metrics = MetricsClient(context)
    val notifications = NotificationStore(context)
    val cti = CtiRepository(context, store)

    /** Brings the background work in line with the stored settings. */
    fun rescheduleNotifications() {
        appScope.launch { NotificationScheduler.apply(context, notifications.settings()) }
    }

    /**
     * After a profile was removed: forget its poll state; without any profile left, stop
     * all background work and blank the widgets.
     */
    fun onProfileRemoved(profileId: String, remaining: Int) {
        appScope.launch {
            notifications.resetState(profileId)
            if (remaining == 0) {
                NotificationScheduler.cancelAll(context)
                WidgetRepository.clear(context)
            } else {
                refreshWidgets()
            }
        }
    }

    /** Fresh widget numbers, e.g. after login; no-op without widgets. */
    fun refreshWidgets() {
        appScope.launch {
            if (WidgetRepository.hasWidgets(context)) {
                WidgetScheduler.schedule(context)
                WidgetScheduler.refreshNow(context)
            }
        }
    }
}

class CsApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifier.createChannels(this)
        // Keep widget refreshes alive across app updates.
        container.appScope.launch {
            if (WidgetRepository.hasWidgets(this@CsApp)) WidgetScheduler.schedule(this@CsApp)
        }
    }
}
