package tech.robben.csmobile.data

import androidx.annotation.StringRes
import tech.robben.csmobile.R
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The data source of the UI. [LapiBackend] uses the Local API, [DemoBackend] makes sample data. */
interface CrowdSecBackend {

    suspend fun verify()

    /**
     * Gives the newest alerts first, without community blocklist imports.
     * @param before cursor for the next page: only alerts that are not newer than this alert
     */
    suspend fun alerts(before: LapiAlert?, ipOrRange: String?, limit: Int): List<LapiAlert>

    suspend fun alert(id: Long): LapiAlert

    /** Gives alerts from attacks that started in the last [since], newest first. */
    suspend fun recentAlerts(since: Duration, limit: Int): List<LapiAlert>

    /** Gives decisions of your agents and manual decisions, but no community blocklist entries. */
    suspend fun activeDecisions(): List<ActiveDecision>

    /** @return the related allowlist entry, or null if there is none */
    suspend fun checkAllowlist(value: String): String?

    suspend fun addDecision(value: String, duration: String, type: String, reason: String)

    suspend fun deleteDecision(id: Long)

    /**
     * Gives a decision a new duration from now. The LAPI cannot change a decision.
     * Thus this function adds a new decision first and then deletes the old decision.
     * The new decision is a manual decision.
     */
    suspend fun extendDecision(item: ActiveDecision, duration: String) {
        val d = item.decision
        val value = d.value ?: throw BackendException("Decision ${d.id} has no value")
        addDecision(value, duration, d.type ?: "ban", d.scenario ?: item.alert.scenario.orEmpty())
        deleteDecision(d.id)
    }

    /**
     * Ends all active decisions that contain an IP or range, or that have this scenario.
     * This includes community blocklist entries.
     * @return the number of decisions
     */
    suspend fun deleteDecisions(ipOrRange: String? = null, scenario: String? = null): Int

    suspend fun allowlists(): List<LapiAllowlist>

    /**
     * Deletes one alert and its decisions.
     * @throws UntrustedIpException if this device is not in `trusted_ips`
     */
    suspend fun deleteAlert(id: Long)

    /** Deletes all alerts for an IP or range. The same restriction applies. */
    suspend fun deleteAlerts(ipOrRange: String): Int

    suspend fun dashboard(window: StatsWindow): DashboardStats
}

data class ActiveDecision(val decision: LapiDecision, val alert: LapiAlert) {
    val key: String get() = decision.id.toString()
    val isManual: Boolean get() = decision.origin.equals("cscli", ignoreCase = true)
}

enum class StatsWindow(@StringRes val labelRes: Int, val lapiDuration: String, val duration: Duration) {
    DAY(R.string.window_day, "24h", Duration.ofHours(24)),
    WEEK(R.string.window_week, "168h", Duration.ofDays(7)),
    MONTH(R.string.window_month, "720h", Duration.ofDays(30)),
}

data class Count(val label: String, val count: Int, val extra: String? = null)

data class TimeBucket(val start: Instant, val count: Int)

data class DashboardStats(
    val window: StatsWindow,
    val alerts: Int,
    val activeDecisions: Int,
    val manualDecisions: Int,
    val topScenarios: List<Count>,
    val topCountries: List<Count>,
    val topSources: List<Count>,
    val topAs: List<Count>,
    /** Alerts for each hour (24 h) or each local day (7 and 30 days), oldest first. */
    val timeline: List<TimeBucket> = emptyList(),
    /** True if the query got the maximum number of alerts. The real numbers can be higher. */
    val truncated: Boolean,
)

open class BackendException(message: String, val status: Int? = null) : Exception(message)

class UntrustedIpException(message: String, val ip: String?) : BackendException(message, 403)

object StatsCalculator {

    fun compute(
        window: StatsWindow,
        alerts: List<LapiAlert>,
        active: List<ActiveDecision>,
        truncated: Boolean,
        top: Int = 5,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): DashboardStats {
        fun <K> topBy(selector: (LapiAlert) -> K?, label: (K) -> String, extra: (K) -> String? = { null }) =
            alerts.mapNotNull(selector)
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .take(top)
                .map { Count(label(it.key), it.value, extra(it.key)) }

        return DashboardStats(
            window = window,
            alerts = alerts.size,
            activeDecisions = active.size,
            manualDecisions = active.count { it.isManual },
            topScenarios = topBy({ it.scenario }, { it }),
            topCountries = topBy({ it.source?.cn?.takeIf(String::isNotBlank) }, { it }, { it }),
            topSources = topBy({ it.source?.display }, { it }),
            topAs = topBy({ it.source?.asName?.takeIf(String::isNotBlank) }, { it }),
            timeline = timeline(window, alerts, now, zone),
            truncated = truncated,
        )
    }

    fun timeline(window: StatsWindow, alerts: List<LapiAlert>, now: Instant, zone: ZoneId): List<TimeBucket> {
        val hourly = window == StatsWindow.DAY
        val count = when (window) {
            StatsWindow.DAY -> 24
            StatsWindow.WEEK -> 7
            StatsWindow.MONTH -> 30
        }
        val local = now.atZone(zone)
        val current = if (hourly) local.truncatedTo(ChronoUnit.HOURS) else local.toLocalDate().atStartOfDay(zone)
        val starts = (count - 1 downTo 0).map { i ->
            (if (hourly) current.minusHours(i.toLong()) else current.minusDays(i.toLong())).toInstant()
        }
        val counts = IntArray(count)
        alerts.forEach { a ->
            val t = a.createdInstant ?: return@forEach
            val idx = starts.indexOfLast { !it.isAfter(t) }
            if (idx >= 0) counts[idx]++
        }
        return starts.mapIndexed { i, s -> TimeBucket(s, counts[i]) }
    }
}
