package dev.csmobile.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.ZoneId

class ApiException(
    message: String,
    val status: Int? = null,
    val code: String? = null,
    val body: JsonObject? = null,
) : Exception(message) {
    val requiresTotp: Boolean
        get() = body?.get("requiresTotp")?.jsonPrimitive?.contentOrNull == "true"
}

/**
 * Thin client for the CrowdSec Web UI HTTP API (see API.md in crowdsec-web-ui).
 *
 * Non-browser clients that send no `Origin` header pass the server's same-origin check,
 * so the app can call state-changing routes with just the session cookie.
 */
class CrowdSecApi(private val session: SessionHolder) {

    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val client = HttpClient(OkHttp) {
        expectSuccess = false
        engine {
            config {
                // A redirect almost always means an auth proxy (Authelia, Authentik …) sits in front.
                followRedirects(false)
                followSslRedirects(false)
            }
            addInterceptor(SessionCookieInterceptor(session))
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 20_000
            connectTimeoutMillis = 10_000
        }
    }

    private val browserTz: String = ZoneId.systemDefault().id

    // --- Auth ---------------------------------------------------------------------------------

    suspend fun authStatus(): AuthStatus = get("/api/auth/status")

    suspend fun login(username: String, password: String, totpCode: String?): JsonObject =
        send(HttpMethod.Post, "/api/auth/login", buildJsonObject {
            put("username", username)
            put("password", password)
            if (!totpCode.isNullOrBlank()) put("totpCode", totpCode.trim())
        })

    suspend fun logout() {
        runCatching { send<JsonObject>(HttpMethod.Post, "/api/auth/logout", JsonObject(emptyMap())) }
        session.clearToken()
    }

    suspend fun config(): AppConfig = get("/api/config")

    // --- Dashboard ----------------------------------------------------------------------------

    suspend fun dashboard(): DashboardStats =
        get("/api/dashboard/stats", "browser_tz" to browserTz)

    // --- Alerts -------------------------------------------------------------------------------

    suspend fun alerts(page: Int, query: String?): Paginated<AlertSummary> = get(
        "/api/alerts",
        "page" to page.toString(),
        "page_size" to PAGE_SIZE.toString(),
        "q" to query?.takeIf { it.isNotBlank() },
        "browser_tz" to browserTz,
    )

    suspend fun alert(instanceId: String?, id: String): AlertDetail =
        get(alertPath(instanceId, id))

    suspend fun deleteAlert(instanceId: String?, id: String): JsonObject =
        send(HttpMethod.Delete, alertPath(instanceId, id))

    private fun alertPath(instanceId: String?, id: String) =
        if (instanceId.isNullOrEmpty()) "/api/alerts/${id.seg()}"
        else "/api/instances/${instanceId.seg()}/alerts/${id.seg()}"

    // --- Decisions ----------------------------------------------------------------------------

    suspend fun decisions(page: Int, query: String?): Paginated<DecisionItem> = get(
        "/api/decisions",
        "page" to page.toString(),
        "page_size" to PAGE_SIZE.toString(),
        "q" to query?.takeIf { it.isNotBlank() },
        "browser_tz" to browserTz,
    )

    /**
     * Adds a manual decision on every instance (`scope: "all"`).
     * Throws [ApiException] with code `ALLOWLISTED` (HTTP 409) when an allowlist covers the value;
     * repeat with [bypassAllowlist] = true to add it anyway.
     */
    suspend fun addDecision(
        value: String,
        duration: String,
        type: String,
        reason: String,
        bypassAllowlist: Boolean = false,
    ): JsonObject = send(HttpMethod.Post, "/api/decisions", buildJsonObject {
        put("ip", value.trim())
        put("duration", duration)
        put("type", type)
        put("reason", reason.ifBlank { "manual (mobile)" })
        put("scope", "all")
        if (bypassAllowlist) put("bypass_allowlist", true)
    })

    suspend fun deleteDecision(instanceId: String?, id: String): JsonObject =
        send(
            HttpMethod.Delete,
            if (instanceId.isNullOrEmpty()) "/api/decisions/${id.seg()}"
            else "/api/instances/${instanceId.seg()}/decisions/${id.seg()}",
        )

    // --- Plumbing -----------------------------------------------------------------------------

    private suspend inline fun <reified T> get(path: String, vararg query: Pair<String, String?>): T =
        decode(execute(HttpMethod.Get, path, null, query))

    private suspend inline fun <reified T> send(method: HttpMethod, path: String, body: JsonObject? = null): T =
        decode(execute(method, path, body, emptyArray<Pair<String, String?>>()))

    private inline fun <reified T> decode(text: String): T = json.decodeFromString(text)

    private suspend fun execute(
        method: HttpMethod,
        path: String,
        body: JsonObject?,
        query: Array<out Pair<String, String?>>,
    ): String {
        val base = session.baseUrl.trimEnd('/')
        if (base.isEmpty()) throw ApiException("No server configured")

        val response: HttpResponse = client.request(base + path) {
            this.method = method
            accept(ContentType.Application.Json)
            query.forEach { (key, value) -> if (value != null) parameter(key, value) }
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(JsonObject.serializer(), body))
            }
        }

        val status = response.status.value
        val text = response.bodyAsText()

        if (status in 300..399) {
            throw ApiException(
                "Redirected to ${response.headers["Location"] ?: "another page"}. " +
                    "Is an auth proxy (e.g. Authelia) in front of the Web UI? " +
                    "Allow /api/* to pass through – the Web UI has its own login.",
                status,
            )
        }

        val isJson = response.contentType()?.match(ContentType.Application.Json) == true
        if (!isJson) {
            throw ApiException(
                "The server did not answer with JSON (HTTP $status). " +
                    "Check the URL (including a base path) and any proxy in front of the Web UI.",
                status,
            )
        }

        // 207 = partial success across several instances; callers inspect the body.
        if (!response.status.isSuccess()) {
            val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            if (status == 401 && obj?.get("requiresTotp") == null) session.clearToken()
            throw ApiException(
                message = obj?.get("error")?.jsonPrimitive?.contentOrNull ?: "HTTP $status",
                status = status,
                code = obj?.get("code")?.jsonPrimitive?.contentOrNull,
                body = obj,
            )
        }
        return text
    }

    private fun String.seg(): String = encodeURLPathPart()

    companion object {
        const val PAGE_SIZE = 50

        /** Human readable reasons from a 409 `ALLOWLISTED` response. */
        fun allowlistReasons(error: ApiException): List<String> =
            (error.body?.get("allowlisted") as? JsonArray).orEmpty().mapNotNull { entry ->
                val obj = entry as? JsonObject ?: return@mapNotNull null
                val instance = obj["instance_name"]?.jsonPrimitive?.contentOrNull
                val reason = obj["reason"]?.jsonPrimitive?.contentOrNull
                listOfNotNull(instance, reason).joinToString(": ").ifBlank { null }
            }
    }
}
