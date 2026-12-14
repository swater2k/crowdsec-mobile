package tech.robben.csmobile.widget

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tech.robben.csmobile.CsApp
import tech.robben.csmobile.R
import tech.robben.csmobile.data.StatsCalculator
import tech.robben.csmobile.data.StatsWindow
import tech.robben.csmobile.notify.NetworkCheck
import java.time.Duration
import java.util.concurrent.TimeUnit

private val Context.widgetStore by preferencesDataStore(name = "widgets")

@Serializable
data class WidgetAlert(
    val id: Long,
    val value: String,
    val country: String? = null,
    val scenario: String? = null,
    val createdAt: String? = null,
)

/** Everything both widgets show; cached so they render instantly and offline. */
@Serializable
data class WidgetSnapshot(
    val updatedAtMillis: Long = 0,
    val alerts24h: Int = 0,
    val truncated: Boolean = false,
    val activeDecisions: Int = 0,
    val manualDecisions: Int = 0,
    val topScenario: String? = null,
    val latest: List<WidgetAlert> = emptyList(),
    /** Why the last refresh failed; the numbers are then from [updatedAtMillis]. */
    val error: String? = null,
    val signedIn: Boolean = true,
    /** Profile the numbers belong to; the name is shown when there are several profiles. */
    val profileId: String? = null,
    val profileLabel: String? = null,
    /** Set when a refresh was requested; shown as "Refreshing …" for a short while. */
    val refreshRequestedMillis: Long = 0,
) {
    fun isRefreshing(now: Long = System.currentTimeMillis()): Boolean =
        refreshRequestedMillis > 0 && now - refreshRequestedMillis < 2 * 60 * 1000
}

object WidgetRepository {

    private const val STATS_LIMIT = 2000
    private const val LATEST = 8
    private val key = stringPreferencesKey("snapshot")
    private val json = Json { ignoreUnknownKeys = true }
    private val refreshLock = Mutex()

    /** Widgets collect this, so every save redraws them – even in a running Glance session. */
    fun flow(context: Context): Flow<WidgetSnapshot?> =
        context.widgetStore.data.map { prefs -> prefs[key]?.let(::decode) }

    suspend fun load(context: Context): WidgetSnapshot? = flow(context).first()

    private fun decode(raw: String): WidgetSnapshot? =
        runCatching { json.decodeFromString(WidgetSnapshot.serializer(), raw) }.getOrNull()

    /**
     * Called from the widget's refresh button. Glance gives a click only about 10 seconds,
     * so the actual fetch runs in WorkManager; the widget shows "Refreshing …" meanwhile.
     */
    suspend fun requestRefresh(context: Context) {
        load(context)?.let { save(context, it.copy(refreshRequestedMillis = System.currentTimeMillis())) }
        WidgetScheduler.refreshNow(context)
    }

    private suspend fun save(context: Context, snapshot: WidgetSnapshot) {
        context.widgetStore.edit { it[key] = json.encodeToString(WidgetSnapshot.serializer(), snapshot) }
    }

    /** Fetches fresh numbers from the LAPI and redraws all widgets. */
    suspend fun refresh(context: Context) = refreshLock.withLock {
        val app = context.applicationContext as CsApp
        val manager = app.container.profiles
        val previous = load(context)

        val snapshot = try {
            val profiles = manager.ensureLoaded()
            val profile = manager.active.value
            val lapi = profile?.let(manager::backendFor)
            val label = profile?.name?.takeIf { profiles.size > 1 }
            when {
                profile == null || lapi == null -> WidgetSnapshot(signedIn = false)
                // Profile switched: don't show the previous profile's numbers with a new name.
                previous?.profileId != null && previous.profileId != profile.id && !NetworkCheck.mayReach(context, profile.url) ->
                    WidgetSnapshot(profileId = profile.id, profileLabel = label, error = context.getString(R.string.widget_no_network))
                !NetworkCheck.mayReach(context, profile.url) ->
                    (previous ?: WidgetSnapshot()).copy(error = context.getString(R.string.widget_no_network), refreshRequestedMillis = 0)
                else -> {
                    val alerts = lapi.recentAlerts(Duration.ofHours(24), STATS_LIMIT)
                    val active = lapi.activeDecisions()
                    val stats = StatsCalculator.compute(StatsWindow.DAY, alerts, active, alerts.size >= STATS_LIMIT)
                    WidgetSnapshot(
                        updatedAtMillis = System.currentTimeMillis(),
                        alerts24h = stats.alerts,
                        truncated = stats.truncated,
                        activeDecisions = stats.activeDecisions,
                        manualDecisions = stats.manualDecisions,
                        topScenario = stats.topScenarios.firstOrNull()?.label,
                        profileId = profile.id,
                        profileLabel = label,
                        latest = alerts.take(LATEST).map {
                            WidgetAlert(
                                id = it.id,
                                value = it.source?.display ?: "?",
                                country = it.source?.cn,
                                scenario = it.scenario,
                                createdAt = it.createdAt,
                            )
                        },
                    )
                }
            }
        } catch (e: CancellationException) {
            // Don't leave the widget stuck on "Refreshing …".
            withContext(NonCancellable) { previous?.let { save(context, it.copy(refreshRequestedMillis = 0)) } }
            throw e
        } catch (e: Exception) {
            (previous ?: WidgetSnapshot()).copy(error = e.message ?: e.javaClass.simpleName, refreshRequestedMillis = 0)
        }

        save(context, snapshot)
        redraw(context)
    }

    /** After sign-out: show "Not signed in" instead of stale numbers. */
    suspend fun clear(context: Context) {
        save(context, WidgetSnapshot(signedIn = false))
        redraw(context)
    }

    suspend fun redraw(context: Context) {
        OverviewWidget().updateAll(context)
        LatestAlertsWidget().updateAll(context)
    }

    suspend fun hasWidgets(context: Context): Boolean {
        val manager = GlanceAppWidgetManager(context)
        return manager.getGlanceIds(OverviewWidget::class.java).isNotEmpty() ||
            manager.getGlanceIds(LatestAlertsWidget::class.java).isNotEmpty()
    }
}

class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WidgetRepository.refresh(applicationContext)
        return Result.success()
    }
}

object WidgetScheduler {
    private const val PERIODIC = "widget-refresh"
    private const val NOW = "widget-refresh-now"
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedule(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WidgetRefreshWorker>(30, TimeUnit.MINUTES).setConstraints(network).build(),
        )
    }

    fun refreshNow(context: Context) {
        // KEEP: a second tap joins the running refresh instead of cancelling it.
        WorkManager.getInstance(context).enqueueUniqueWork(
            NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<WidgetRefreshWorker>().setConstraints(network).build(),
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).run {
            cancelUniqueWork(PERIODIC)
            cancelUniqueWork(NOW)
        }
    }
}
