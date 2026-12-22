package tech.robben.csmobile.data

import androidx.annotation.StringRes
import tech.robben.csmobile.R
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Everything the UI needs from a CrowdSec installation.
 *
 * [LapiBackend] talks to the Local API directly. Other sources (another dashboard's API,
 * a demo backend for screenshots …) can be added by implementing this interface.
 */
interface CrowdSecBackend {

    /** Logs in and checks that the credentials work. */
    suspend fun verify()

    /**
     * Newest alerts first, without community blocklist imports.
     * @param before only alerts created at or before this one (cursor for the next page)
     * @param ipOrRange optional server-side filter
     */
    suspend fun alerts(before: LapiAlert?, ipOrRange: String?, limit: Int): List<LapiAlert>

    suspend fun alert(id: Long): LapiAlert

    /** Alerts created within [since], newest first, without community blocklist imports. */
    suspend fun recentAlerts(since: Duration, limit: Int): List<LapiAlert>

    /** Decisions that are still in force, from your own agents and manual bans. */
    suspend fun activeDecisions(): List<ActiveDecision>

    /** @return the matching allowlist entry, or null when the value is not allowlisted. */
    suspend fun checkAllowlist(value: String): String?

    /** Adds a decision the same way `cscli decisions add` does. */
    suspend fun addDecision(value: String, duration: String, type: String, reason: String)

    suspend fun deleteDecision(id: Long)

    /**
     * Gives a decision a new duration from now. The LAPI cannot change a decision, so a new one
     * (same value, type and reason) is added first and the old one removed afterwards –
     * the value is never unprotected in between. The new one counts as a manual decision.
     */
    suspend fun extendDecision(item: ActiveDecision, duration: String) {
        val d = item.decision
        val value = d.value ?: throw BackendException("Decision ${d.id} has no value")
        addDecision(value, duration, d.type ?: "ban", d.scenario ?: item.alert.scenario.orEmpty())
        deleteDecision(d.id)
    }

    /**
     * Expires all active decisions for an IP/range (including decisions on ranges that
     * contain it) or for an exact scenario name. Community blocklist entries included.
     * @return number of decisions removed
     */
    suspend fun deleteDecisions(ipOrRange: String? = null, scenario: String? = null): Int

    /** All allowlists with their entries (read-only for machines). */
    suspend fun allowlists(): List<LapiAllowlist>

    /**
     * Deletes one alert and its decisions. The LAPI allows this only from trusted IPs.
     * @throws UntrustedIpException when this device is not in `trusted_ips`
     */
    suspend fun deleteAlert(id: Long)

    /** Deletes all alerts (and their decisions) for an IP or range; same restriction. */
    suspend fun deleteAlerts(ipOrRange: String): Int

    suspend fun dashboard(window: StatsWindow): DashboardStats

}

/** An active decision together with the alert that created it. */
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

/** One bar of the dashboard chart: alerts from [start] for one hour (24 h window) or one day. */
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
    /** Alerts per hour (24 h) or per local day (7 and 30 days), oldest first. */
    val timeline: List<TimeBucket> = emptyList(),
    /** True when the alert query hit its limit, so the numbers are a lower bound. */
    val truncated: Boolean,
    val generatedAt: Instant = Instant.now(),
)

/** Raised when an allowlist covers the value; repeat with the user's consent to override. */
class AllowlistedException(val value: String, val reason: String) :
    Exception("$value is allowlisted ($reason)")

open class BackendException(message: String, val status: Int? = null) : Exception(message)

/** The LAPI refused an admin action because the caller's IP is not trusted. */
class UntrustedIpException(message: String, val ip: String?) : BackendException(message, 403)

/** Pure aggregation so it can be unit-tested and reused by other backends. */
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

    /** Buckets aligned to full local hours or days, ending with the current one. */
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
            // Last bucket whose start is not after the alert.
            val idx = starts.indexOfLast { !it.isAfter(t) }
            if (idx >= 0) counts[idx]++
        }
        return starts.mapIndexed { i, s -> TimeBucket(s, counts[i]) }
    }
}
