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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tech.robben.csmobile.CsApp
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
)

object WidgetRepository {

    private const val STATS_LIMIT = 2000
    private const val LATEST = 8
    private val key = stringPreferencesKey("snapshot")
    private val json = Json { ignoreUnknownKeys = true }
    private val refreshLock = Mutex()

    suspend fun load(context: Context): WidgetSnapshot? {
        val raw = context.widgetStore.data.first()[key] ?: return null
        return runCatching { json.decodeFromString(WidgetSnapshot.serializer(), raw) }.getOrNull()
    }

    private suspend fun save(context: Context, snapshot: WidgetSnapshot) {
        context.widgetStore.edit { it[key] = json.encodeToString(WidgetSnapshot.serializer(), snapshot) }
    }

    /** Fetches fresh numbers from the LAPI and redraws all widgets. */
    suspend fun refresh(context: Context) = refreshLock.withLock {
        val app = context.applicationContext as CsApp
        val lapi = app.container.lapi
        val previous = load(context)

        val snapshot = try {
            val profile = if (lapi.ensureRestored()) lapi.currentProfile else null
            when {
                profile == null -> WidgetSnapshot(signedIn = false)
                !NetworkCheck.mayReach(context, profile.url) ->
                    (previous ?: WidgetSnapshot()).copy(error = "No Wi-Fi or VPN")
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
            throw e
        } catch (e: Exception) {
            (previous ?: WidgetSnapshot()).copy(error = e.message ?: e.javaClass.simpleName)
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
        WorkManager.getInstance(context).enqueueUniqueWork(
            NOW, ExistingWorkPolicy.REPLACE,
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
