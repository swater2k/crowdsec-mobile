package tech.robben.csmobile.data

import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Made-up data for screenshots and for trying the app without a LAPI.
 *
 * All addresses come from the documentation ranges (RFC 5737, RFC 3849), so screenshots
 * never show real attackers or the user's network. Changes (ban, unban, delete) live in
 * memory only and are gone after the app restarts.
 */
class DemoBackend : CrowdSecBackend {

    private val lock = Any()
    private val nextId = AtomicLong(5000)
    private var alerts: List<LapiAlert> = generate(Instant.now())

    override suspend fun verify() = Unit

    override suspend fun alerts(before: LapiAlert?, ipOrRange: String?, limit: Int): List<LapiAlert> {
        val filter = ipOrRange?.let(IpRange::parse)
        return snapshot()
            .filter { a ->
                filter == null || (IpRange.parse(a.source?.display)?.overlaps(filter) == true)
            }
            .filter { a ->
                before == null || olderThan(a, before)
            }
            .take(limit)
    }

    override suspend fun alert(id: Long): LapiAlert =
        snapshot().firstOrNull { it.id == id } ?: throw BackendException("Alert $id not found", 404)

    override suspend fun recentAlerts(since: Duration, limit: Int): List<LapiAlert> {
        val from = Instant.now().minus(since)
        return snapshot().filter { (it.createdInstant ?: Instant.MIN).isAfter(from) }.take(limit)
    }

    override suspend fun activeDecisions(): List<ActiveDecision> {
        val now = Instant.now()
        return snapshot().flatMap { a -> a.activeDecisions(now).map { ActiveDecision(it, a) } }
    }

    override suspend fun checkAllowlist(value: String): String? {
        val target = IpRange.parse(value) ?: return null
        return ALLOWLIST.firstOrNull { IpRange.parse(it.value)?.overlaps(target) == true }?.let { "homelab" }
    }

    override suspend fun addDecision(value: String, duration: String, type: String, reason: String) {
        val now = Instant.now()
        val hours = duration.removeSuffix("h").toLongOrNull() ?: 4
        val id = nextId.incrementAndGet()
        val scenario = "manual '$type' from 'mobile'"
        val alert = LapiAlert(
            id = id,
            machineId = "mobile",
            createdAt = now.toString(),
            scenario = scenario,
            message = reason.ifBlank { scenario },
            eventsCount = 1,
            startAt = now.toString(),
            stopAt = now.toString(),
            source = LapiSource(scope = if ('/' in value) "Range" else "Ip", value = value.trim()),
            decisions = listOf(
                LapiDecision(
                    id = id, origin = "cscli", type = type, scope = if ('/' in value) "Range" else "Ip",
                    value = value.trim(), duration = duration, until = now.plus(Duration.ofHours(hours)).toString(),
                    scenario = reason.ifBlank { scenario },
                ),
            ),
        )
        synchronized(lock) { alerts = listOf(alert) + alerts }
    }

    override suspend fun deleteDecision(id: Long) {
        expire { it.id == id }
    }

    override suspend fun deleteDecisions(ipOrRange: String?, scenario: String?): Int {
        val target = ipOrRange?.let(IpRange::parse)
        return expire { d ->
            (target != null && IpRange.parse(d.value)?.overlaps(target) == true) ||
                (scenario != null && d.scenario == scenario)
        }
    }

    override suspend fun allowlists(): List<LapiAllowlist> = listOf(
        LapiAllowlist(
            name = "homelab",
            description = "Monitoring and VPN",
            items = ALLOWLIST,
            createdAt = Instant.now().minus(Duration.ofDays(90)).toString(),
        ),
    )

    override suspend fun deleteAlert(id: Long) {
        synchronized(lock) { alerts = alerts.filterNot { it.id == id } }
    }

    override suspend fun deleteAlerts(ipOrRange: String): Int {
        val target = IpRange.parse(ipOrRange) ?: return 0
        synchronized(lock) {
            val keep = alerts.filterNot { IpRange.parse(it.source?.display)?.overlaps(target) == true }
            val removed = alerts.size - keep.size
            alerts = keep
            return removed
        }
    }

    override suspend fun dashboard(window: StatsWindow): DashboardStats {
        val from = Instant.now().minus(window.duration)
        val inWindow = snapshot().filter { (it.createdInstant ?: Instant.MIN).isAfter(from) }
        return StatsCalculator.compute(window, inWindow, activeDecisions(), truncated = false)
    }

    private fun snapshot(): List<LapiAlert> = synchronized(lock) { alerts }

    /** Lets matching active decisions run out now, like the LAPI does on delete. */
    private fun expire(predicate: (LapiDecision) -> Boolean): Int {
        val now = Instant.now()
        var count = 0
        synchronized(lock) {
            alerts = alerts.map { a ->
                if (a.decisions.isNullOrEmpty()) return@map a
                a.copy(decisions = a.allDecisions.map { d ->
                    if (d.isActive(now) && predicate(d)) {
                        count++
                        d.copy(until = now.minusSeconds(1).toString())
                    } else {
                        d
                    }
                })
            }
        }
        return count
    }

    private fun olderThan(a: LapiAlert, cursor: LapiAlert): Boolean {
        val ta = a.createdInstant ?: return false
        val tc = cursor.createdInstant ?: return false
        return ta.isBefore(tc) || (ta == tc && a.id < cursor.id)
    }

    private data class Attacker(val ip: String, val cn: String, val asNumber: String, val asName: String)

    private companion object {
        val ATTACKERS = listOf(
            Attacker("203.0.113.47", "NL", "64501", "Example Hosting B.V."),
            Attacker("203.0.113.112", "NL", "64501", "Example Hosting B.V."),
            Attacker("198.51.100.23", "US", "64502", "Sample Cloud LLC"),
            Attacker("198.51.100.201", "US", "64502", "Sample Cloud LLC"),
            Attacker("192.0.2.88", "DE", "64503", "Demo Netz GmbH"),
            Attacker("203.0.113.9", "CN", "64504", "Illustrative Telecom"),
            Attacker("198.51.100.77", "RU", "64505", "Placeholder Networks"),
            Attacker("192.0.2.150", "FR", "64506", "Exemple Serveurs SAS"),
            Attacker("203.0.113.180", "BR", "64507", "Modelo Internet Ltda"),
            Attacker("198.51.100.140", "SG", "64508", "Specimen Data Pte"),
            Attacker("2001:db8:4f::17", "DE", "64503", "Demo Netz GmbH"),
            Attacker("192.0.2.33", "GB", "64509", "Mock Hosting Ltd"),
        )

        val SCENARIOS = listOf(
            "crowdsecurity/ssh-bf" to "ssh",
            "crowdsecurity/ssh-slow-bf" to "ssh",
            "crowdsecurity/http-probing" to "http",
            "crowdsecurity/http-sensitive-files" to "http",
            "crowdsecurity/http-crawl-non_statics" to "http",
            "crowdsecurity/http-bad-user-agent" to "http",
            "crowdsecurity/appsec-vpatch" to "appsec",
            "LePresidente/authelia-bf" to "authelia",
            "crowdsecurity/http-cve-2021-41773" to "http",
        )

        val MACHINES = listOf("proxy", "nas", "vps-edge")

        val ALLOWLIST = listOf(
            LapiAllowlistItem(value = "192.0.2.10", description = "Uptime monitor"),
            LapiAllowlistItem(value = "198.51.100.0/28", description = "Office VPN"),
        )

        /** About a week of alerts, newest first; the last few hours still have active bans. */
        fun generate(now: Instant): List<LapiAlert> {
            val random = Random(42)
            var id = 4000L
            val result = mutableListOf<LapiAlert>()
            var minutesAgo = 6L
            while (minutesAgo < 7 * 24 * 60) {
                // Busier lately, quieter further back.
                val attacker = ATTACKERS[if (random.nextInt(3) == 0) random.nextInt(4) else random.nextInt(ATTACKERS.size)]
                val (scenario, _) = SCENARIOS[random.nextInt(SCENARIOS.size)]
                val created = now.minus(Duration.ofMinutes(minutesAgo))
                val banHours = if (scenario.contains("appsec") || scenario.contains("cve")) 24L else 4L
                val alertId = ++id
                val scope = "Ip"
                result += LapiAlert(
                    id = alertId,
                    machineId = MACHINES[random.nextInt(MACHINES.size)],
                    createdAt = created.toString(),
                    scenario = scenario,
                    scenarioVersion = "0.${random.nextInt(1, 9)}",
                    message = "Ip ${attacker.ip} performed '$scenario' (${random.nextInt(6, 40)} events over ${random.nextInt(2, 60)}s)",
                    eventsCount = random.nextInt(6, 40),
                    startAt = created.minusSeconds(30).toString(),
                    stopAt = created.toString(),
                    source = LapiSource(
                        scope = scope, value = attacker.ip, ip = attacker.ip,
                        range = if (':' in attacker.ip) "2001:db8:4f::/48" else attacker.ip.substringBeforeLast('.') + ".0/24",
                        asNumber = attacker.asNumber, asName = attacker.asName, cn = attacker.cn,
                    ),
                    decisions = listOf(
                        LapiDecision(
                            id = alertId, origin = "crowdsec", type = "ban", scope = scope, value = attacker.ip,
                            duration = "${banHours}h", until = created.plus(Duration.ofHours(banHours)).toString(),
                            scenario = scenario,
                        ),
                    ),
                )
                minutesAgo += if (minutesAgo < 24 * 60) random.nextLong(15, 75) else random.nextLong(60, 300)
            }
            // One manual ban, as set from the app or cscli.
            val manual = now.minus(Duration.ofHours(2))
            result += LapiAlert(
                id = ++id,
                machineId = "mobile",
                createdAt = manual.toString(),
                scenario = "manual 'ban' from 'mobile'",
                message = "Port scan seen in firewall log",
                eventsCount = 1,
                startAt = manual.toString(),
                stopAt = manual.toString(),
                source = LapiSource(scope = "Range", value = "198.51.100.64/27", range = "198.51.100.64/27"),
                decisions = listOf(
                    LapiDecision(
                        id = id, origin = "cscli", type = "ban", scope = "Range", value = "198.51.100.64/27",
                        duration = "168h", until = manual.plus(Duration.ofDays(7)).toString(),
                        scenario = "Port scan seen in firewall log",
                    ),
                ),
            )
            return result.sortedByDescending { it.createdInstant }
        }
    }
}

/** Fake Prometheus counters for the machines & bouncers view of the demo profile. */
object DemoMetrics {
    fun snapshot(nowMillis: Long = System.currentTimeMillis()): MetricsSnapshot {
        val seconds = nowMillis / 1000 % 1_000_000
        return MetricsSnapshot(
            takenAtMillis = nowMillis,
            machines = listOf(
                MachineStats("proxy", 120_000 + seconds / 2, 40_000 + seconds / 30, 900 + seconds / 900),
                MachineStats("nas", 80_000 + seconds / 3, 30_000 + seconds / 30, 120 + seconds / 3600),
                MachineStats("vps-edge", 95_000 + seconds / 2, 35_000 + seconds / 30, 600 + seconds / 1200),
                MachineStats("mobile", 1_200, 0, 14),
            ),
            bouncers = listOf(
                BouncerStats("caddy", 300_000 + seconds, 2_100 + seconds / 600, 290_000 + seconds),
                BouncerStats("firewall", 50_000 + seconds / 10, 400 + seconds / 3600, 49_000 + seconds / 10),
                BouncerStats("homeassistant", 9_000, 12, 8_900),
            ),
        )
    }
}
