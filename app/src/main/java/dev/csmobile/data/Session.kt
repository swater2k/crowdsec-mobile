package dev.csmobile.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.Interceptor
import okhttp3.Response

/** Name of the HTTP-only session cookie the CrowdSec Web UI sets after login. */
const val SESSION_COOKIE = "crowdsec_web_ui_session"

/**
 * In-memory view of the current server and session, backed by [SecureStore].
 * The Web UI has no bearer-token API, so the app keeps the session cookie itself.
 */
class SessionHolder(private val store: SecureStore, private val scope: CoroutineScope) {

    @Volatile var baseUrl: String = ""
        private set

    @Volatile var username: String? = null
        private set

    @Volatile var token: String? = null
        private set

    suspend fun restore(): Boolean {
        val stored = store.load()
        baseUrl = stored.serverUrl.orEmpty()
        username = stored.username
        token = stored.token
        return baseUrl.isNotEmpty()
    }

    suspend fun setServer(url: String, user: String?) {
        if (url != baseUrl) clearToken()
        baseUrl = url
        username = user
        store.saveServer(url, user)
    }

    fun updateToken(newToken: String?) {
        if (newToken == token) return
        token = newToken
        scope.launch { store.saveToken(newToken) }
    }

    fun clearToken() = updateToken(null)
}

/**
 * Sends the stored session cookie with every request and picks up renewed or
 * cleared cookies from `Set-Cookie` (the server refreshes the session daily).
 */
class SessionCookieInterceptor(private val session: SessionHolder) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val token = session.token
        val request = if (token != null) {
            chain.request().newBuilder().header("Cookie", "$SESSION_COOKIE=$token").build()
        } else {
            chain.request()
        }

        val response = chain.proceed(request)
        response.headers("Set-Cookie")
            .firstOrNull { it.startsWith("$SESSION_COOKIE=") }
            ?.let { header ->
                val value = header.substringAfter('=').substringBefore(';').trim()
                val deleted = value.isEmpty() || header.contains("max-age=0", ignoreCase = true)
                session.updateToken(if (deleted) null else value)
            }
        return response
    }
}
