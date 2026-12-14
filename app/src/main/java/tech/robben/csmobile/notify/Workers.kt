package tech.robben.csmobile.notify

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import tech.robben.csmobile.CsApp
import tech.robben.csmobile.data.StatsWindow
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Periodic check for new alerts. The LAPI has no push channel, so the app polls –
 * Android runs periodic work at most every 15 minutes.
 */
class PollWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as CsApp).container
        val store = container.notifications
        val settings = store.settings()
        if (!settings.pollingNeeded) return Result.success()

        val lapi = container.lapi
        if (!lapi.ensureRestored()) return Result.success()
        val profile = lapi.currentProfile ?: return Result.success()

        // A LAN/VPN-only LAPI can't be reached from mobile data without VPN: not a failure.
        if (!NetworkCheck.mayReach(applicationContext, profile.url)) return Result.success()

        val state = store.state()
        val now = Instant.now()

        try {
            val lastCheck = if (state.lastSuccessMillis > 0) Instant.ofEpochMilli(state.lastSuccessMillis) else now.minus(Duration.ofHours(1))
            // Margin for clock skew and alerts that the LAPI stores with a slight delay.
            val window = Duration.between(lastCheck, now).plusMinutes(5).coerceAtMost(Duration.ofHours(24))
            val alerts = lapi.recentAlerts(window, limit = 500)

            var lastSeen = state.lastSeenAlertId
            if (lastSeen < 0) {
                // First run: remember where we are instead of reporting history.
                lastSeen = alerts.maxOfOrNull { it.id } ?: 0
            } else {
                val fresh = alerts
                    .filter { it.id > state.lastSeenAlertId }
                    // Bans placed from this app need no notification.
                    .filterNot { it.machineId == profile.machineId }
                    .sortedBy { it.id }

                val important = if (settings.importantScenarios) fresh.filter { settings.isImportant(it.scenario) } else emptyList()
                important.forEach { Notifier.important(applicationContext, it) }

                if (settings.newDecisions) {
                    val importantIds = important.map { it.id }.toSet()
                    val withDecisions = fresh.filter { alert ->
                        alert.id !in importantIds && alert.allDecisions.any { !it.isFromCommunityLists }
                    }
                    Notifier.newDecisions(applicationContext, withDecisions)
                }
                lastSeen = maxOf(lastSeen, fresh.maxOfOrNull { it.id } ?: lastSeen)
            }

            if (state.unreachableNotified && settings.unreachable) Notifier.reachableAgain(applicationContext)
            store.saveState(PollState(lastSeen, now.toEpochMilli(), consecutiveFailures = 0, unreachableNotified = false))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failures = state.consecutiveFailures + 1
            var notified = state.unreachableNotified
            if (settings.unreachable && !notified && failures >= FAILURES_BEFORE_ALERT) {
                Notifier.unreachable(applicationContext, failures, e.message)
                notified = true
            }
            store.saveState(state.copy(consecutiveFailures = failures, unreachableNotified = notified))
        }
        // Never retry early – the next period is the retry.
        return Result.success()
    }

    companion object {
        const val FAILURES_BEFORE_ALERT = 3
    }
}

class DailySummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as CsApp).container
        if (!container.notifications.settings().dailySummary) return Result.success()
        val lapi = container.lapi
        if (!lapi.ensureRestored()) return Result.success()
        val profile = lapi.currentProfile ?: return Result.success()
        if (!NetworkCheck.mayReach(applicationContext, profile.url)) return Result.success()
        return try {
            Notifier.dailySummary(applicationContext, lapi.dashboard(StatsWindow.DAY))
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Try again a little later, but give up for today after a few attempts.
            if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }
}

object NotificationScheduler {
    private const val POLL = "poll"
    private const val POLL_NOW = "poll-now"
    private const val DAILY = "daily-summary"

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun apply(context: Context, settings: NotificationSettings) {
        val wm = WorkManager.getInstance(context)

        if (settings.pollingNeeded) {
            val request = PeriodicWorkRequestBuilder<PollWorker>(settings.intervalMinutes.toLong(), TimeUnit.MINUTES)
                .setConstraints(network)
                .build()
            wm.enqueueUniquePeriodicWork(POLL, ExistingPeriodicWorkPolicy.UPDATE, request)
        } else {
            wm.cancelUniqueWork(POLL)
        }

        if (settings.dailySummary) {
            val request = PeriodicWorkRequestBuilder<DailySummaryWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(millisUntilNext(settings.dailyHour), TimeUnit.MILLISECONDS)
                .setConstraints(network)
                .build()
            // Re-enqueue so a changed hour takes effect.
            wm.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
        } else {
            wm.cancelUniqueWork(DAILY)
        }
    }

    fun checkNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            POLL_NOW, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<PollWorker>().setConstraints(network).build(),
        )
    }

    fun cancelAll(context: Context) {
        val wm = WorkManager.getInstance(context)
        listOf(POLL, POLL_NOW, DAILY).forEach(wm::cancelUniqueWork)
    }

    private fun millisUntilNext(hour: Int): Long {
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        var next = now.toLocalDate().atTime(hour.coerceIn(0, 23), 0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now.atZone(zone), next.atZone(zone)).toMillis()
    }
}

/** Decides whether a background check makes sense on the current network. */
object NetworkCheck {

    fun mayReach(context: Context, url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull() ?: return true
        if (!isPrivateAddress(host)) return true
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        // Private addresses are only reachable at home (Wi-Fi/Ethernet) or through a VPN.
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun isPrivateAddress(host: String): Boolean {
        val parts = host.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")
        return parts[0] == 10 ||
            (parts[0] == 172 && parts[1] in 16..31) ||
            (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 100 && parts[1] in 64..127) // CGNAT range used by Tailscale/NetBird
    }
}
