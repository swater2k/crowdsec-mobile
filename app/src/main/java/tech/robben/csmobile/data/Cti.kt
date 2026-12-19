package tech.robben.csmobile.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/*
 * Optional lookups in the CrowdSec CTI (https://cti.api.crowdsec.net/v2/smoke/{ip}).
 * Only on the user's tap, only for single public IPs, cached for a day because the free
 * community key has a small monthly quota.
 */

@Serializable
data class CtiLabel(
    val name: String? = null,
    val label: String? = null,
    val description: String? = null,
) {
    val text: String get() = label?.takeIf { it.isNotBlank() } ?: name.orEmpty()
}

@Serializable
data class CtiLocation(
    val country: String? = null,
    val city: String? = null,
)

@Serializable
data class CtiHistory(
    @SerialName("first_seen") val firstSeen: String? = null,
    @SerialName("last_seen") val lastSeen: String? = null,
    @SerialName("days_age") val daysAge: Int? = null,
)

@Serializable
data class CtiClassifications(
    val classifications: List<CtiLabel> = emptyList(),
    @SerialName("false_positives") val falsePositives: List<CtiLabel> = emptyList(),
)

@Serializable
data class CtiScore(
    val aggressiveness: Int? = null,
    val threat: Int? = null,
    val trust: Int? = null,
    val anomaly: Int? = null,
    val total: Int? = null,
)

@Serializable
data class CtiScores(
    val overall: CtiScore? = null,
    @SerialName("last_day") val lastDay: CtiScore? = null,
)

/** The parts of the smoke answer the app shows; everything else is ignored. */
@Serializable
data class CtiInfo(
    val ip: String? = null,
    @SerialName("ip_range") val ipRange: String? = null,
    @SerialName("as_name") val asName: String? = null,
    @SerialName("as_num") val asNum: String? = null,
    val location: CtiLocation? = null,
    @SerialName("reverse_dns") val reverseDns: String? = null,
    val reputation: String? = null,
    val confidence: String? = null,
    @SerialName("background_noise") val backgroundNoise: String? = null,
    val behaviors: List<CtiLabel> = emptyList(),
    val classifications: CtiClassifications? = null,
    @SerialName("attack_details") val attackDetails: List<CtiLabel> = emptyList(),
    val history: CtiHistory? = null,
    val scores: CtiScores? = null,
    @SerialName("target_countries") val targetCountries: Map<String, Int> = emptyMap(),
)

/** One lookup result. [info] is null when the CTI does not know the IP (HTTP 404). */
data class CtiResult(
    val info: CtiInfo?,
    val fetchedAtMillis: Long,
    /** Remaining quota if the API reported it in a header. */
    val remaining: Int?,
)

class CtiException(val kind: Kind, message: String) : Exception(message) {
    enum class Kind { NO_KEY, INVALID_KEY, QUOTA, NETWORK, UNEXPECTED }
}

@Serializable
private data class CachedCti(val fetchedAt: Long, val raw: String?, val remaining: Int? = null)

private val Context.ctiCache by preferencesDataStore(name = "cti_cache")

class CtiRepository(private val context: Context, private val store: SecureStore) {

    private val cacheKey = stringPreferencesKey("entries")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
    private val mapSerializer = MapSerializer(String.serializer(), CachedCti.serializer())

    val hasKey = store.hasCtiKey

    /** Cached result younger than [MAX_AGE_MS], without using quota. */
    suspend fun cached(ip: String): CtiResult? {
        val entry = entries()[ip] ?: return null
        if (System.currentTimeMillis() - entry.fetchedAt > MAX_AGE_MS) return null
        return entry.toResult()
    }

    /** Asks the CTI and caches the answer. Costs one unit of the key's quota. */
    suspend fun lookup(ip: String): CtiResult = withContext(Dispatchers.IO) {
        val key = store.ctiKey() ?: throw CtiException(CtiException.Kind.NO_KEY, "No CTI key")
        val url = URL(BASE + URLEncoder.encode(ip, "UTF-8"))
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("x-api-key", key)
            setRequestProperty("Accept", "application/json")
        }
        try {
            val status = try {
                connection.responseCode
            } catch (e: IOException) {
                throw CtiException(CtiException.Kind.NETWORK, e.message ?: e.javaClass.simpleName)
            }
            val remaining = connection.headerFields.entries
                .firstOrNull { (name, _) -> name != null && name.contains("remaining", ignoreCase = true) }
                ?.value?.firstOrNull()?.trim()?.toIntOrNull()
            val raw = when (status) {
                200 -> connection.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                401, 403 -> throw CtiException(CtiException.Kind.INVALID_KEY, "HTTP $status")
                429 -> throw CtiException(CtiException.Kind.QUOTA, "HTTP 429")
                else -> throw CtiException(CtiException.Kind.UNEXPECTED, "HTTP $status")
            }
            val entry = CachedCti(System.currentTimeMillis(), raw, remaining)
            val result = entry.toResult()
                ?: throw CtiException(CtiException.Kind.UNEXPECTED, "Unreadable answer")
            save(ip, entry)
            result
        } finally {
            connection.disconnect()
        }
    }

    suspend fun clearCache() {
        context.ctiCache.edit { it.remove(cacheKey) }
    }

    private fun CachedCti.toResult(): CtiResult? {
        // Local copy: the compiler does not smart-cast the receiver's property inside the lambda.
        val body: String? = raw
        val info = if (body == null) {
            null
        } else {
            runCatching { json.decodeFromString(CtiInfo.serializer(), body) }.getOrNull() ?: return null
        }
        return CtiResult(info, fetchedAt, remaining)
    }

    private suspend fun entries(): Map<String, CachedCti> {
        val raw = context.ctiCache.data.first()[cacheKey] ?: return emptyMap()
        return runCatching { json.decodeFromString(mapSerializer, raw) }.getOrDefault(emptyMap())
    }

    private suspend fun save(ip: String, entry: CachedCti) {
        val now = System.currentTimeMillis()
        val kept = (entries() + (ip to entry))
            .filterValues { now - it.fetchedAt <= MAX_AGE_MS }
            .entries.sortedByDescending { it.value.fetchedAt }
            .take(MAX_ENTRIES)
            .associate { it.key to it.value }
        context.ctiCache.edit { it[cacheKey] = json.encodeToString(mapSerializer, kept) }
    }

    companion object {
        private const val BASE = "https://cti.api.crowdsec.net/v2/smoke/"
        const val MAX_AGE_MS = 24 * 60 * 60 * 1000L
        private const val MAX_ENTRIES = 200

        /** Web page of an IP in the CTI; viewable in the browser without a key. */
        fun webUrl(ip: String): String = "https://app.crowdsec.net/cti/" + URLEncoder.encode(ip, "UTF-8")
    }

    /** Why a value must not be sent to the CTI, or null when it may. */
    enum class Blocked { RANGE, NOT_PUBLIC, PROTECTED }
}

/** Decides whether [value] may leave the device for a CTI lookup. */
fun ctiBlockReason(value: String, protectedIps: List<String>): CtiRepository.Blocked? {
    val range = IpRange.parse(value) ?: return CtiRepository.Blocked.RANGE
    if (!range.isSingle) return CtiRepository.Blocked.RANGE
    if (!range.isPublic) return CtiRepository.Blocked.NOT_PUBLIC
    if (ProtectedIps(protectedIps).matches(value)) return CtiRepository.Blocked.PROTECTED
    return null
}
