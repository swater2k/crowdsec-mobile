package tech.robben.csmobile.data

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import tech.robben.csmobile.BuildConfig
import tech.robben.csmobile.R
import java.net.ConnectException
import java.net.URI
import java.net.UnknownHostException

/** Requests per machine (agent) since the LAPI started. */
data class MachineStats(
    val name: String,
    val requests: Long,
    val heartbeats: Long,
    val alertsPushed: Long,
)

/** Requests per bouncer since the LAPI started. */
data class BouncerStats(
    val name: String,
    val requests: Long,
    /** Decision queries that returned something / nothing. */
    val decisionsOk: Long,
    val decisionsEmpty: Long,
)

data class MetricsSnapshot(
    val takenAtMillis: Long,
    val machines: List<MachineStats>,
    val bouncers: List<BouncerStats>,
)

/**
 * Reads the LAPI's Prometheus endpoint (default port 6060). The LAPI API itself has no
 * list of machines or bouncers; these counters are the only remote source for them.
 * The endpoint has no authentication – keep it behind your firewall.
 */
class MetricsClient(private val context: Context) {

    private val client = HttpClient(OkHttp) {
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 20_000
            connectTimeoutMillis = 10_000
        }
    }

    suspend fun fetch(url: String): MetricsSnapshot {
        if (url.startsWith("demo:")) return DemoMetrics.snapshot()
        val response = try {
            client.get(url) { header(HttpHeaders.UserAgent, "lapi-mobile/" + BuildConfig.VERSION_NAME) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            throw BackendException(context.getString(R.string.err_host))
        } catch (e: ConnectException) {
            throw BackendException(context.getString(R.string.err_metrics_refused))
        } catch (e: Exception) {
            throw BackendException(
                if (e.javaClass.simpleName.contains("Timeout")) context.getString(R.string.err_metrics_timeout)
                else e.message ?: e.javaClass.simpleName
            )
        }
        val status = response.status.value
        if (!response.status.isSuccess()) {
            throw BackendException(context.getString(R.string.err_metrics_http, status), status)
        }
        return parse(response.bodyAsText())
    }

    companion object {
        private val line = Regex("""^([a-zA-Z_:][a-zA-Z0-9_:]*)(\{([^}]*)\})?\s+(\S+)""")
        private val label = Regex("""([a-zA-Z_][a-zA-Z0-9_]*)="((?:[^"\\]|\\.)*)"""")

        private fun sum(a: Long, b: Long): Long = a + b

        /** "http://lapi:8080" -> "http://lapi:6060/metrics" */
        fun suggestUrl(lapiUrl: String?): String {
            val host = runCatching { URI(lapiUrl).host }.getOrNull() ?: return ""
            return "http://$host:6060/metrics"
        }

        /** Parses the Prometheus text format, keeping only the LAPI request counters. */
        fun parse(text: String, now: Long = System.currentTimeMillis()): MetricsSnapshot {
            val machineRequests = mutableMapOf<String, Long>()
            val machineHeartbeats = mutableMapOf<String, Long>()
            val machineAlerts = mutableMapOf<String, Long>()
            val bouncerRequests = mutableMapOf<String, Long>()
            val bouncerOk = mutableMapOf<String, Long>()
            val bouncerEmpty = mutableMapOf<String, Long>()

            text.lineSequence().forEach { raw ->
                if (raw.isBlank() || raw.startsWith("#")) return@forEach
                val m = line.find(raw.trim()) ?: return@forEach
                val name = m.groupValues[1]
                val labels = label.findAll(m.groupValues[3]).associate { it.groupValues[1] to it.groupValues[2] }
                val value = m.groupValues[4].toDoubleOrNull()?.toLong() ?: return@forEach

                when (name) {
                    "cs_lapi_machine_requests_total" -> {
                        val machine = labels["machine"] ?: return@forEach
                        machineRequests.merge(machine, value, ::sum)
                        val route = labels["route"].orEmpty()
                        if (route.endsWith("/heartbeat")) machineHeartbeats.merge(machine, value, ::sum)
                        if (route.endsWith("/alerts") && labels["method"] == "POST") machineAlerts.merge(machine, value, ::sum)
                    }
                    "cs_lapi_bouncer_requests_total" -> {
                        val bouncer = labels["bouncer"] ?: return@forEach
                        bouncerRequests.merge(bouncer, value, ::sum)
                    }
                    "cs_lapi_decisions_ok_total" -> labels["bouncer"]?.let { bouncerOk.merge(it, value, ::sum) }
                    "cs_lapi_decisions_ko_total" -> labels["bouncer"]?.let { bouncerEmpty.merge(it, value, ::sum) }
                }
            }

            return MetricsSnapshot(
                takenAtMillis = now,
                machines = machineRequests.map { (n, r) ->
                    MachineStats(n, r, machineHeartbeats[n] ?: 0, machineAlerts[n] ?: 0)
                }.sortedBy { it.name.lowercase() },
                bouncers = bouncerRequests.map { (n, r) ->
                    BouncerStats(n, r, bouncerOk[n] ?: 0, bouncerEmpty[n] ?: 0)
                }.sortedBy { it.name.lowercase() },
            )
        }
    }
}
