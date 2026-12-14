package tech.robben.csmobile

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import tech.robben.csmobile.data.LapiBackend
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
    val lapi = LapiBackend(store, context)
    val metrics = MetricsClient(context)
    val notifications = NotificationStore(context)

    /** Brings the background work in line with the stored settings. */
    fun rescheduleNotifications() {
        appScope.launch { NotificationScheduler.apply(context, notifications.settings()) }
    }

    /** Called after sign-out: no background checks without credentials. */
    fun stopNotifications() {
        NotificationScheduler.cancelAll(context)
        appScope.launch {
            notifications.resetState()
            WidgetRepository.clear(context)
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
