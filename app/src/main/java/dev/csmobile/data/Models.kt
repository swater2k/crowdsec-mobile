package dev.csmobile.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

/**
 * The Web UI types many IDs as `string | number` (see shared/contracts.ts).
 * This reads either and always exposes a String.
 */
object FlexStringSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FlexString", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String {
        val input = decoder as? JsonDecoder ?: return decoder.decodeString()
        val element = input.decodeJsonElement()
        return (element as? JsonPrimitive)?.content ?: element.toString()
    }

    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

// --- Auth & config ---------------------------------------------------------------------------

@Serializable
data class AuthStatus(
    val authEnabled: Boolean = true,
    val setupRequired: Boolean = false,
    val authenticated: Boolean = false,
    val user: SessionUser? = null,
    val oidcEnabled: Boolean = false,
    val passwordLoginDisabled: Boolean = false,
    val passwordChangeRequired: Boolean = false,
)

@Serializable
data class SessionUser(
    val username: String? = null,
    val role: String? = null,
)

@Serializable
data class AppConfig(
    val permissions: Permissions = Permissions(),
    val instances: List<InstanceSummary> = emptyList(),
    @SerialName("simulations_enabled") val simulationsEnabled: Boolean = false,
)

@Serializable
data class Permissions(
    val mode: String = "read-only",
    @SerialName("can_manage_enforcement") val canManageEnforcement: Boolean = false,
)

@Serializable
data class InstanceSummary(
    val id: String,
    val name: String,
)

// --- Pagination -------------------------------------------------------------------------------

@Serializable
data class Pagination(
    val page: Int = 1,
    @SerialName("page_size") val pageSize: Int = 50,
    val total: Int = 0,
    @SerialName("total_pages") val totalPages: Int = 0,
)

@Serializable
data class Paginated<T>(
    val data: List<T> = emptyList(),
    val pagination: Pagination = Pagination(),
)

// --- Alerts -----------------------------------------------------------------------------------

@Serializable
data class AlertSource(
    val ip: String? = null,
    val value: String? = null,
    val range: String? = null,
    val scope: String? = null,
    val cn: String? = null,
    val city: String? = null,
    @SerialName("as_name") val asName: String? = null,
    @Serializable(with = FlexStringSerializer::class)
    @SerialName("as_number") val asNumber: String? = null,
) {
    val display: String get() = ip ?: value ?: range ?: "?"
}

@Serializable
data class Decision(
    @Serializable(with = FlexStringSerializer::class) val id: String,
    val type: String? = null,
    val value: String? = null,
    val duration: String? = null,
    @SerialName("stop_at") val stopAt: String? = null,
    val origin: String? = null,
    val scenario: String? = null,
    val expired: Boolean = false,
    val simulated: Boolean = false,
)

/** List row of `GET /api/alerts?page=…` (SlimAlert). */
@Serializable
data class AlertSummary(
    @Serializable(with = FlexStringSerializer::class) val id: String,
    @SerialName("instance_id") val instanceId: String? = null,
    @SerialName("instance_name") val instanceName: String? = null,
    @SerialName("created_at") val createdAt: String,
    val scenario: String? = null,
    val message: String? = null,
    @SerialName("events_count") val eventsCount: Int? = null,
    val source: AlertSource? = null,
    val target: String? = null,
    val decisions: List<Decision> = emptyList(),
    val simulated: Boolean = false,
) {
    val activeDecisions: Int get() = decisions.count { !it.expired }
}

/** `GET /api/alerts/:id` and `GET /api/instances/:instanceId/alerts/:id` (AlertRecord). */
@Serializable
data class AlertDetail(
    @Serializable(with = FlexStringSerializer::class) val id: String,
    @SerialName("instance_id") val instanceId: String? = null,
    @SerialName("instance_name") val instanceName: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("start_at") val startAt: String? = null,
    @SerialName("stop_at") val stopAt: String? = null,
    val scenario: String? = null,
    val kind: String? = null,
    val message: String? = null,
    val source: AlertSource? = null,
    @SerialName("events_count") val eventsCount: Int? = null,
    @SerialName("machine_id") val machineId: String? = null,
    @SerialName("machine_alias") val machineAlias: String? = null,
    val target: String? = null,
    val targets: List<String> = emptyList(),
    val decisions: List<Decision> = emptyList(),
    val simulated: Boolean = false,
)

// --- Decisions --------------------------------------------------------------------------------

@Serializable
data class DecisionDetail(
    val origin: String? = null,
    val type: String? = null,
    val action: String? = null,
    val country: String? = null,
    @SerialName("as") val asName: String? = null,
    val duration: String? = null,
    val expiration: String? = null,
    @Serializable(with = FlexStringSerializer::class)
    @SerialName("alert_id") val alertId: String? = null,
    val target: String? = null,
)

/** List row of `GET /api/decisions?page=…` (DecisionListItem). */
@Serializable
data class DecisionItem(
    @Serializable(with = FlexStringSerializer::class) val id: String,
    @SerialName("instance_id") val instanceId: String? = null,
    @SerialName("instance_name") val instanceName: String? = null,
    @SerialName("created_at") val createdAt: String,
    val scenario: String? = null,
    val message: String? = null,
    val value: String? = null,
    val expired: Boolean = false,
    val simulated: Boolean = false,
    val detail: DecisionDetail = DecisionDetail(),
)

// --- Dashboard --------------------------------------------------------------------------------

@Serializable
data class DashboardTotals(
    val alerts: Int = 0,
    val decisions: Int = 0,
    val simulatedAlerts: Int = 0,
    val simulatedDecisions: Int = 0,
)

@Serializable
data class StatItem(
    val label: String,
    val count: Int,
    val value: String? = null,
    val countryCode: String? = null,
)

@Serializable
data class DashboardStats(
    val pending: Boolean = false,
    val stale: Boolean = false,
    val totals: DashboardTotals = DashboardTotals(),
    val topScenarios: List<StatItem> = emptyList(),
    val topCountries: List<StatItem> = emptyList(),
    val topIPs: List<StatItem> = emptyList(),
    val topTargets: List<StatItem> = emptyList(),
)
