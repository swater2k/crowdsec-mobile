package tech.robben.csmobile.notify

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.StringRes
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.robben.csmobile.CsApp
import tech.robben.csmobile.R
import tech.robben.csmobile.data.ActiveDecision
import tech.robben.csmobile.data.LapiProfile
import tech.robben.csmobile.data.ProtectedIps
import tech.robben.csmobile.data.StatsWindow
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** The LAPI cannot push alerts. Android starts periodic work at intervals of 15 minutes or more. */
class PollWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    // Two checks at the same time must not change the same state.
    override suspend fun doWork(): Result = stateLock.withLock { Result.success(workDataOf(OUTCOME to check())) }

    private fun str(@StringRes id: Int, vararg args: Any): String = applicationContext.getString(id, *args)

    private suspend fun check(): String {
        val container = (applicationContext as CsApp).container
        val settings = container.notifications.settings()
        if (!settings.pollingNeeded) return str(R.string.outcome_off)

        val profiles = container.profiles.ensureLoaded()
        if (profiles.isEmpty()) return str(R.string.outcome_signed_out)
        val labelled = profiles.size > 1
        val allowUnban = !container.store.lock().any

        return profiles.map { profile ->
            val origin = Notifier.Origin(profile.id, profile.name.takeIf { labelled }, allowUnban)
            val outcome = checkProfile(profile, origin, settings)
            if (labelled) "${profile.name}: $outcome" else outcome
        }.joinToString("\n")
    }

    private suspend fun checkProfile(profile: LapiProfile, origin: Notifier.Origin, settings: NotificationSettings): String {
        val container = (applicationContext as CsApp).container
        val store = container.notifications
        val lapi = container.profiles.backendFor(profile)

        // Mobile data without a VPN cannot reach a private address. This is not a failure.
        if (!NetworkCheck.mayReach(applicationContext, profile.url)) {
            return str(R.string.outcome_no_network)
        }

        val state = store.state(profile.id)
        val now = Instant.now()
        val quiet = settings.isQuiet(LocalTime.now().hour)

        try {
            val lastCheck = if (state.lastSuccessMillis > 0) Instant.ofEpochMilli(state.lastSuccessMillis) else now.minus(Duration.ofHours(1))
            // The LAPI filters by the start of the attack. A slow attack can start hours before its alert.
            val window = Duration.between(lastCheck, now).plusHours(6).coerceAtMost(Duration.ofHours(30))
            val alerts = lapi.recentAlerts(window, limit = 500)
            // Get all data before the first notification. If a request fails, the next check must not send it again.
            val ownIps = ProtectedIps(if (settings.protectOwnIps) settings.protectedIps else emptyList())
            val ownIpHits = if (ownIps.isEmpty) emptyList()
            else lapi.activeDecisions().filter { ownIps.matches(it.decision.value) }

            var lastSeen = state.lastSeenAlertId
            val outcome: String
            if (lastSeen < 0) {
                // The first check must not report old alerts.
                lastSeen = alerts.maxOfOrNull { it.id } ?: 0
                outcome = str(R.string.outcome_first)
            } else {
                val fresh = alerts
                    .filter { it.id > state.lastSeenAlertId }
                    // Ignore decisions from this app.
                    .filterNot { it.machineId == profile.machineId }
                    .sortedBy { it.id }

                val important = if (settings.importantScenarios) fresh.filter { settings.isImportant(it.scenario) } else emptyList()
                important.forEach { Notifier.important(applicationContext, it, origin, silent = quiet && !settings.quietKeepImportant) }

                if (settings.newDecisions) {
                    val importantIds = important.map { it.id }.toSet()
                    val withDecisions = fresh.filter { alert ->
                        alert.id !in importantIds && alert.allDecisions.any { !it.isFromCommunityLists }
                    }
                    Notifier.newDecisions(applicationContext, withDecisions, origin, silent = quiet)
                }
                lastSeen = maxOf(lastSeen, fresh.maxOfOrNull { it.id } ?: lastSeen)
                outcome = str(R.string.outcome_ok, fresh.size, important.size)
            }

            reportOwnIps(profile, ownIpHits, origin)

            if (state.unreachableNotified && settings.unreachable) Notifier.reachableAgain(applicationContext, origin, silent = quiet)
            store.saveState(profile.id, PollState(lastSeen, now.toEpochMilli(), consecutiveFailures = 0, unreachableNotified = false))
            val withOwnIp = if (ownIpHits.isNotEmpty()) outcome + " · " + str(R.string.outcome_own_ip, ownIpHits.size) else outcome
            return if (quiet) withOwnIp + " · " + str(R.string.outcome_quiet) else withOwnIp
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failures = state.consecutiveFailures + 1
            var notified = state.unreachableNotified
            if (settings.unreachable && !notified && failures >= FAILURES_BEFORE_ALERT) {
                Notifier.unreachable(applicationContext, failures, e.message, origin, silent = quiet)
                notified = true
            }
            store.saveState(profile.id, state.copy(consecutiveFailures = failures, unreachableNotified = notified))
            val counter = if (settings.unreachable) "$failures/$FAILURES_BEFORE_ALERT" else "$failures"
            return str(R.string.outcome_failed, counter, e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun reportOwnIps(profile: LapiProfile, hits: List<ActiveDecision>, origin: Notifier.Origin) {
        val store = (applicationContext as CsApp).container.notifications
        val reported = store.reportedOwnIpDecisions(profile.id)
        hits.filter { it.key !in reported }.forEach { Notifier.ownIpBlocked(applicationContext, it, origin) }
        // If an IP is banned again, the app must report it again.
        store.saveReportedOwnIpDecisions(profile.id, hits.map { it.key }.toSet())
    }

    companion object {
        const val FAILURES_BEFORE_ALERT = 3
        const val OUTCOME = "outcome"
        private val stateLock = Mutex()
    }
}

class DailySummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as CsApp).container
        if (!container.notifications.settings().dailySummary) return Result.success()
        val profiles = container.profiles.ensureLoaded()
        val labelled = profiles.size > 1
        var failed = false
        for (profile in profiles) {
            if (!NetworkCheck.mayReach(applicationContext, profile.url)) continue
            try {
                val stats = container.profiles.backendFor(profile).dashboard(StatsWindow.DAY)
                Notifier.dailySummary(applicationContext, stats, Notifier.Origin(profile.id, profile.name.takeIf { labelled }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
            }
        }
        return if (failed && runAttemptCount < 3) Result.retry() else Result.success()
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
            // A new hour is only effective in a new request.
            wm.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
        } else {
            wm.cancelUniqueWork(DAILY)
        }
    }

    /**
     * If a check is in progress, waits for its result. A replacement cancels the check too early
     * to count a failure.
     */
    suspend fun checkNow(context: Context): String {
        val wm = WorkManager.getInstance(context)
        val running = wm.getWorkInfosForUniqueWorkFlow(POLL_NOW).first().firstOrNull { !it.state.isFinished }
        val id = running?.id ?: OneTimeWorkRequestBuilder<PollWorker>().build()
            .also { wm.enqueueUniqueWork(POLL_NOW, ExistingWorkPolicy.KEEP, it) }
            .id
        val info = wm.getWorkInfoByIdFlow(id).filterNotNull().first { it.state.isFinished }
        return info.outputData.getString(PollWorker.OUTCOME) ?: context.getString(R.string.outcome_state, info.state.name.lowercase())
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

object NetworkCheck {

    fun mayReach(context: Context, url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull() ?: return true
        if (!isPrivateAddress(host)) return true
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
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
            (parts[0] == 100 && parts[1] in 64..127) // CGNAT, used by Tailscale and NetBird
    }
}
