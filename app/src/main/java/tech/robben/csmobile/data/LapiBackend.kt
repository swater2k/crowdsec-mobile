package tech.robben.csmobile.data

import android.content.Context
import androidx.annotation.StringRes
import tech.robben.csmobile.BuildConfig
import tech.robben.csmobile.R
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import javax.net.ssl.SSLException

/**
 * Talks to the CrowdSec Local API as a dedicated machine (watcher).
 *
 * Bouncer API keys can only read decisions, so the app logs in like `cscli` does:
 * `POST /v1/watchers/login` returns a JWT that is valid for one hour. The token lives only in
 * memory; when it expires or the LAPI answers 401, the backend logs in again with the stored
 * machine credentials.
 */
class LapiBackend(
    private val store: SecureStore,
    private val context: Context,
) : CrowdSecBackend {

    /** User-facing texts come from resources so they follow the app language. */
    private fun str(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)


    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        encodeDefaults = true
    }

    private val client = HttpClient(OkHttp) {
        expectSuccess = false
        engine {
            config {
                // The LAPI never redirects – a redirect means a proxy with its own login in between.
                followRedirects(false)
                followSslRedirects(false)
            }
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 10_000
        }
    }

    @Volatile private var profile: LapiProfile? = null
    private var token: String? = null
    private var tokenExpiry: Instant = Instant.EPOCH
    private val authMutex = Mutex()

    val currentProfile: LapiProfile? get() = profile

    // --- Connection lifecycle -----------------------------------------------------------------

    /** Loads stored credentials. Returns false when the user has to sign in. */
    suspend fun restore(): Boolean {
        profile = store.load()
        return profile != null
    }

    /** For background work: loads the stored profile if the app process was just started. */
    suspend fun ensureRestored(): Boolean = profile != null || restore()

    /** Tries the credentials and stores them only if the LAPI accepts them. */
    suspend fun connect(newProfile: LapiProfile) {
        authMutex.withLock {
            profile = newProfile
            token = null
            login()
        }
        store.save(newProfile)
    }

    override suspend fun verify() {
        authMutex.withLock { login() }
    }

    override suspend fun signOut() {
        authMutex.withLock {
            token = null
            profile = null
        }
        store.forgetPassword()
    }

    // --- Alerts -------------------------------------------------------------------------------

    override suspend fun alerts(before: LapiAlert?, ipOrRange: String?, limit: Int): List<LapiAlert> {
        val query = mutableListOf(
            "include_capi" to "false",
            "limit" to limit.toString(),
        )
        // The LAPI has no offset; page with "created at or before the oldest alert we have".
        before?.createdInstant?.let { oldest ->
            val seconds = Duration.between(oldest, Instant.now()).seconds.coerceAtLeast(0)
            query += "created_before" to "${seconds}s"
        }
        if (!ipOrRange.isNullOrBlank()) query += "ip" to ipOrRange.trim()

        return decodeList(authed(HttpMethod.Get, "/v1/alerts", query = query))
    }

    override suspend fun recentAlerts(since: Duration, limit: Int): List<LapiAlert> =
        decodeList(
            authed(
                HttpMethod.Get, "/v1/alerts",
                query = listOf(
                    "since" to "${since.seconds.coerceAtLeast(60)}s",
                    "include_capi" to "false",
                    "limit" to limit.toString(),
                ),
            )
        )

    override suspend fun alert(id: Long): LapiAlert =
        json.decodeFromString(authed(HttpMethod.Get, "/v1/alerts/$id"))

    // --- Decisions ----------------------------------------------------------------------------

    override suspend fun activeDecisions(): List<ActiveDecision> {
        val alerts: List<LapiAlert> = decodeList(
            authed(
                HttpMethod.Get, "/v1/alerts",
                query = listOf(
                    "has_active_decision" to "true",
                    "include_capi" to "false",
                    "limit" to ACTIVE_DECISIONS_LIMIT.toString(),
                ),
            )
        )
        val now = Instant.now()
        return alerts
            .flatMap { alert ->
                alert.allDecisions
                    .filter { it.isActive(now) && !it.isFromCommunityLists }
                    .map { ActiveDecision(it, alert) }
            }
            .distinctBy { it.decision.id }
            .sortedByDescending { it.alert.createdInstant }
    }

    override suspend fun checkAllowlist(value: String): String? {
        val target = value.trim()
        // Bulk endpoint first: it also takes ranges, which a path parameter cannot carry.
        try {
            val text = authed(
                HttpMethod.Post, "/v1/allowlists/check",
                body = json.encodeToString(BulkCheckAllowlistRequest.serializer(), BulkCheckAllowlistRequest(listOf(target))),
            )
            val result = json.decodeFromString(BulkCheckAllowlistResponse.serializer(), text)
            return result.results.firstOrNull()?.allowlists?.joinToString("; ")?.ifBlank { "allowlist" }
        } catch (e: BackendException) {
            if ((e.status ?: 0) !in NOT_SUPPORTED) throw e
        }
        if ('/' in target) return null
        return try {
            val text = authed(HttpMethod.Get, "/v1/allowlists/check/${target.encodeURLPathPart()}")
            val result = json.decodeFromString(CheckAllowlistResponse.serializer(), text)
            if (result.allowlisted) result.reason?.ifBlank { null } ?: "allowlist" else null
        } catch (e: BackendException) {
            // LAPI older than 1.6.x: no central allowlists.
            if ((e.status ?: 0) in NOT_SUPPORTED) null else throw e
        }
    }

    override suspend fun addDecision(value: String, duration: String, type: String, reason: String) {
        val target = value.trim()
        val scope = if ('/' in target) "Range" else "Ip"
        val machine = profile?.machineId ?: "mobile"
        val scenario = reason.trim().ifEmpty { "manual '$type' from '$machine'" }
        val now = DateTimeFormatter.ISO_INSTANT.format(Instant.now().truncatedTo(ChronoUnit.SECONDS))

        val alert = NewAlert(
            scenario = scenario,
            message = scenario,
            startAt = now,
            stopAt = now,
            source = NewSource(scope = scope, value = target, ip = target),
            decisions = listOf(
                NewDecision(duration = duration, scope = scope, value = target, type = type, scenario = scenario)
            ),
        )
        authed(
            HttpMethod.Post, "/v1/alerts",
            body = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(NewAlert.serializer()), listOf(alert)),
        )
    }

    override suspend fun deleteDecision(id: Long) {
        authed(HttpMethod.Delete, "/v1/decisions/$id")
    }

    override suspend fun deleteDecisions(ipOrRange: String?, scenario: String?): Int {
        val query = buildList {
            ipOrRange?.trim()?.takeIf { it.isNotEmpty() }?.let { add((if ('/' in it) "range" else "ip") to it) }
            scenario?.trim()?.takeIf { it.isNotEmpty() }?.let { add("scenario" to it) }
        }
        // An empty filter would expire every decision on the LAPI.
        require(query.isNotEmpty()) { "A filter is required" }
        val text = authed(HttpMethod.Delete, "/v1/decisions", query = query)
        return json.decodeFromString(LapiDeleteResponse.serializer(), text).count
    }

    override suspend fun allowlists(): List<LapiAllowlist> =
        decodeList(authed(HttpMethod.Get, "/v1/allowlists", query = listOf("with_content" to "true")))

    override suspend fun deleteAlert(id: Long) {
        trustedOnly { authed(HttpMethod.Delete, "/v1/alerts/$id") }
    }

    override suspend fun deleteAlerts(ipOrRange: String): Int {
        val target = ipOrRange.trim()
        require(target.isNotEmpty()) { "A filter is required" }
        val text = trustedOnly {
            authed(HttpMethod.Delete, "/v1/alerts", query = listOf((if ('/' in target) "range" else "ip") to target))
        }
        return json.decodeFromString(LapiDeleteResponse.serializer(), text).count
    }

    /** Turns the LAPI's "access forbidden from this IP (x)" into a helpful message. */
    private suspend fun trustedOnly(block: suspend () -> String): String = try {
        block()
    } catch (e: BackendException) {
        if (e.status != 403) throw e
        val ip = Regex("[(]([^)]+)[)]").find(e.message.orEmpty())?.groupValues?.get(1)
        throw UntrustedIpException(str(R.string.err_untrusted, ip ?: "?"), ip)
    }

    // --- Dashboard ----------------------------------------------------------------------------

    override suspend fun dashboard(window: StatsWindow): DashboardStats {
        val alerts: List<LapiAlert> = decodeList(
            authed(
                HttpMethod.Get, "/v1/alerts",
                query = listOf(
                    "since" to window.lapiDuration,
                    "include_capi" to "false",
                    "limit" to STATS_LIMIT.toString(),
                ),
            )
        )
        val active = activeDecisions()
        return StatsCalculator.compute(window, alerts, active, truncated = alerts.size >= STATS_LIMIT)
    }

    // --- Plumbing -----------------------------------------------------------------------------

    private inline fun <reified T> decodeList(text: String): List<T> =
        if (text.isBlank() || text.trim() == "null") emptyList() else json.decodeFromString(text)

    private suspend fun ensureToken(): String = authMutex.withLock {
        val current = token
        if (current != null && Instant.now().isBefore(tokenExpiry.minusSeconds(60))) current else login()
    }

    /** Must be called with [authMutex] held. */
    private suspend fun login(): String {
        val p = profile ?: throw BackendException(str(R.string.err_not_connected))
        val body = json.encodeToString(WatcherAuthRequest.serializer(), WatcherAuthRequest(p.machineId, p.password))
        val (status, text) = raw(HttpMethod.Post, "/v1/watchers/login", body, emptyList(), bearer = null)
        if (status !in 200..299) {
            val detail = errorMessage(text)
            throw BackendException(
                when (status) {
                    401, 403 -> str(R.string.err_login_rejected, detail)
                    else -> str(R.string.err_login_failed, status, detail)
                },
                status,
            )
        }
        val response = json.decodeFromString(WatcherAuthResponse.serializer(), text)
        val newToken = response.token ?: throw BackendException(str(R.string.err_no_token))
        token = newToken
        tokenExpiry = parseLapiTime(response.expire) ?: Instant.now().plusSeconds(50 * 60)
        return newToken
    }

    private suspend fun authed(
        method: HttpMethod,
        path: String,
        body: String? = null,
        query: List<Pair<String, String>> = emptyList(),
    ): String {
        repeat(2) { attempt ->
            val bearer = ensureToken()
            val (status, text) = raw(method, path, body, query, bearer)
            if (status == 401 && attempt == 0) {
                authMutex.withLock { if (token == bearer) token = null }
                return@repeat
            }
            if (status !in 200..299) {
                throw BackendException(errorMessage(text).ifBlank { "HTTP $status" }, status)
            }
            return text
        }
        throw BackendException(str(R.string.err_session_rejected), 401)
    }

    private suspend fun raw(
        method: HttpMethod,
        path: String,
        body: String?,
        query: List<Pair<String, String>>,
        bearer: String?,
    ): Pair<Int, String> {
        val base = profile?.url?.trimEnd('/') ?: throw BackendException(str(R.string.err_not_connected))

        val response = try {
            client.request(base + path) {
                this.method = method
                accept(ContentType.Application.Json)
                // The LAPI rejects a login whose User-Agent is not exactly "<name>/<version>"
                // and stores the version part, so it shows up in `cscli machines list`.
                header(HttpHeaders.UserAgent, USER_AGENT)
                query.forEach { (key, value) -> parameter(key, value) }
                if (bearer != null) header(HttpHeaders.Authorization, "Bearer $bearer")
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw BackendException(networkMessage(e))
        }

        val status = response.status.value
        val text = response.bodyAsText()

        if (status in 300..399) {
            throw BackendException(
                str(R.string.err_redirect, response.headers[HttpHeaders.Location] ?: str(R.string.err_redirect_other)),
                status,
            )
        }
        val isJson = response.contentType()?.match(ContentType.Application.Json) == true
        if (!isJson && text.isNotBlank()) {
            throw BackendException(
                str(R.string.err_unexpected, status),
                status,
            )
        }
        return status to text
    }

    private fun errorMessage(text: String): String =
        runCatching { json.decodeFromString(LapiErrorResponse.serializer(), text) }
            .getOrNull()
            ?.let { listOfNotNull(it.message, it.errors).joinToString(": ") }
            ?.takeIf { it.isNotBlank() }
            ?: text.take(200)

    private fun networkMessage(e: Exception): String = when (e) {
        is UnknownHostException -> str(R.string.err_host)
        is ConnectException -> str(R.string.err_refused)
        is SocketTimeoutException -> str(R.string.err_timeout)
        is SSLException -> str(R.string.err_tls, e.message.orEmpty())
        else ->
            // Ktor wraps connect/request timeouts in its own exception types.
            if (e.javaClass.simpleName.contains("Timeout")) str(R.string.err_timeout)
            else e.message ?: e.javaClass.simpleName
    }

    private companion object {
        const val USER_AGENT = "lapi-mobile/" + BuildConfig.VERSION_NAME
        const val ACTIVE_DECISIONS_LIMIT = 1000
        const val STATS_LIMIT = 2000
        val NOT_SUPPORTED = setOf(404, 405)
    }
}
