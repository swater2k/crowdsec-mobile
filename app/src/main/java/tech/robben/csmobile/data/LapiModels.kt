package tech.robben.csmobile.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime

/*
 * Data classes for the CrowdSec Local API v1.
 * Reference: pkg/models/localapi_swagger.yaml in crowdsecurity/crowdsec.
 */

@Serializable
data class WatcherAuthRequest(
    @SerialName("machine_id") val machineId: String,
    val password: String,
)

@Serializable
data class WatcherAuthResponse(
    val code: Int? = null,
    val expire: String? = null,
    val token: String? = null,
)

@Serializable
data class LapiErrorResponse(
    val message: String? = null,
    val errors: String? = null,
)

@Serializable
data class CheckAllowlistResponse(
    val allowlisted: Boolean = false,
    val reason: String? = null,
)

@Serializable
data class BulkCheckAllowlistRequest(val targets: List<String>)

@Serializable
data class BulkCheckAllowlistResult(
    val target: String? = null,
    val allowlists: List<String> = emptyList(),
)

@Serializable
data class BulkCheckAllowlistResponse(
    val results: List<BulkCheckAllowlistResult> = emptyList(),
)

@Serializable
data class LapiAllowlistItem(
    val value: String? = null,
    val description: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val expiration: String? = null,
)

@Serializable
data class LapiAllowlist(
    val name: String,
    val description: String? = null,
    val items: List<LapiAllowlistItem>? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("console_managed") val consoleManaged: Boolean = false,
)

@Serializable
data class LapiDeleteResponse(
    val nbDeleted: String? = null,
) {
    val count: Int get() = nbDeleted?.toIntOrNull() ?: 0
}

@Serializable
data class LapiSource(
    val scope: String? = null,
    val value: String? = null,
    val ip: String? = null,
    val range: String? = null,
    @SerialName("as_number") val asNumber: String? = null,
    @SerialName("as_name") val asName: String? = null,
    val cn: String? = null,
) {
    val display: String get() = value?.takeIf { it.isNotBlank() } ?: ip ?: range ?: "?"
}

@Serializable
data class LapiDecision(
    val id: Long = 0,
    val uuid: String? = null,
    val origin: String? = null,
    val type: String? = null,
    val scope: String? = null,
    val value: String? = null,
    val duration: String? = null,
    val until: String? = null,
    val scenario: String? = null,
    val simulated: Boolean = false,
) {
    @Transient
    private val receivedAt: Instant = Instant.now()

    /** The LAPI sends no `until` in alerts, only the remaining time. This time is negative after the end. */
    val untilInstant: Instant?
        get() = parseLapiTime(until) ?: parseGoDuration(duration)?.let { receivedAt.plus(it) }

    fun isActive(now: Instant = Instant.now()): Boolean = untilInstant?.isAfter(now) ?: true

    val isFromCommunityLists: Boolean
        get() = origin.equals("CAPI", ignoreCase = true) || origin.equals("lists", ignoreCase = true)
}

@Serializable
data class LapiMetaItem(
    val key: String? = null,
    val value: String? = null,
)

@Serializable
data class LapiEvent(
    val timestamp: String? = null,
    val meta: List<LapiMetaItem>? = null,
)

@Serializable
data class LapiAlert(
    val id: Long = 0,
    val uuid: String? = null,
    @SerialName("machine_id") val machineId: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val scenario: String? = null,
    @SerialName("scenario_version") val scenarioVersion: String? = null,
    val message: String? = null,
    @SerialName("events_count") val eventsCount: Int? = null,
    @SerialName("start_at") val startAt: String? = null,
    @SerialName("stop_at") val stopAt: String? = null,
    val capacity: Int? = null,
    val leakspeed: String? = null,
    val simulated: Boolean = false,
    val remediation: Boolean? = null,
    val events: List<LapiEvent>? = null,
    val decisions: List<LapiDecision>? = null,
    val source: LapiSource? = null,
    val meta: List<LapiMetaItem>? = null,
    val labels: List<String>? = null,
    val kind: String? = null,
) {
    val createdInstant: Instant? get() = parseLapiTime(createdAt)
    val allDecisions: List<LapiDecision> get() = decisions.orEmpty()
    fun activeDecisions(now: Instant = Instant.now()) = allDecisions.filter { it.isActive(now) }
}

/** Body for `POST /v1/alerts`. It has the same structure as the alert from `cscli decisions add`. */
@Serializable
data class NewAlert(
    val scenario: String,
    @SerialName("scenario_hash") val scenarioHash: String = "",
    @SerialName("scenario_version") val scenarioVersion: String = "",
    val message: String,
    @SerialName("events_count") val eventsCount: Int = 1,
    @SerialName("start_at") val startAt: String,
    @SerialName("stop_at") val stopAt: String,
    val capacity: Int = 0,
    val leakspeed: String = "0",
    val simulated: Boolean = false,
    val remediation: Boolean = true,
    val events: List<LapiEvent> = emptyList(),
    val source: NewSource,
    val decisions: List<NewDecision>,
)

@Serializable
data class NewSource(
    val scope: String,
    val value: String,
    val ip: String,
    val range: String = "",
    @SerialName("as_name") val asName: String = "",
    @SerialName("as_number") val asNumber: String = "",
    val cn: String = "",
)

@Serializable
data class NewDecision(
    val duration: String,
    val scope: String,
    val value: String,
    val type: String,
    val scenario: String,
    val origin: String = "cscli",
)

private val goDuration = Regex("""([+-]?)((?:\d+(?:\.\d+)?(?:h|ms|m|s|us|µs|ns))+)""")
private val goDurationPart = Regex("""(\d+(?:\.\d+)?)(h|ms|m|s|us|µs|ns)""")

/** Reads a Go duration, for example "3h59m58s" or "-26h0m3s". */
fun parseGoDuration(value: String?): Duration? {
    val match = goDuration.matchEntire(value?.trim().orEmpty()) ?: return null
    val seconds = goDurationPart.findAll(match.groupValues[2]).sumOf { part ->
        part.groupValues[1].toDouble() * when (part.groupValues[2]) {
            "h" -> 3600.0
            "m" -> 60.0
            "s" -> 1.0
            "ms" -> 1e-3
            "ns" -> 1e-9
            else -> 1e-6
        }
    }
    val millis = (seconds * 1000).toLong()
    return Duration.ofMillis(if (match.groupValues[1] == "-") -millis else millis)
}

fun parseLapiTime(value: String?): Instant? {
    if (value.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
        ?: runCatching { Instant.parse(value) }.getOrNull()
}
