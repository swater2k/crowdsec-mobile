package tech.robben.csmobile.notify

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.notificationStore by preferencesDataStore(name = "notifications")

/** What the user wants to be told about. Everything is off until they turn it on. */
data class NotificationSettings(
    /** One grouped notification per check with the new decisions of your own agents. */
    val newDecisions: Boolean = false,
    /** Alerts whose scenario contains one of [importantPatterns] get their own notification. */
    val importantScenarios: Boolean = false,
    val importantPatterns: List<String> = DEFAULT_PATTERNS,
    val dailySummary: Boolean = false,
    /** Local hour (0–23) for the daily summary. */
    val dailyHour: Int = 20,
    /** Tell the user when the LAPI fails several checks in a row. */
    val unreachable: Boolean = false,
    val intervalMinutes: Int = 15,
    /** Alarm when one of [protectedIps] (own IPs, family, office …) gets a decision. */
    val protectOwnIps: Boolean = false,
    val protectedIps: List<String> = emptyList(),
    /** Between [quietStart] and [quietEnd] (local hours) notifications arrive without sound or pop-up. */
    val quietHours: Boolean = false,
    val quietStart: Int = 22,
    val quietEnd: Int = 7,
    /** Important scenarios keep their sound during quiet hours. The own-IP alarm always does. */
    val quietKeepImportant: Boolean = true,
) {
    /** True when [hour] (0–23) lies in the quiet window; the window may span midnight. */
    fun isQuiet(hour: Int): Boolean {
        if (!quietHours || quietStart == quietEnd) return false
        return if (quietStart < quietEnd) hour in quietStart until quietEnd
        else hour >= quietStart || hour < quietEnd
    }

    val pollingNeeded: Boolean get() =
        newDecisions || importantScenarios || unreachable || (protectOwnIps && protectedIps.isNotEmpty())

    fun isImportant(scenario: String?): Boolean {
        if (scenario.isNullOrBlank()) return false
        val s = scenario.lowercase()
        return importantPatterns.any { it.isNotBlank() && s.contains(it.lowercase()) }
    }

    companion object {
        val DEFAULT_PATTERNS = listOf("appsec", "authelia")
        val INTERVALS = listOf(15, 30, 60)
    }
}

/** Bookkeeping of the background check. */
data class PollState(
    /** Highest alert ID already seen; -1 until the first successful check. */
    val lastSeenAlertId: Long = -1,
    val lastSuccessMillis: Long = 0,
    val consecutiveFailures: Int = 0,
    val unreachableNotified: Boolean = false,
)

class NotificationStore(private val context: Context) {

    private object Keys {
        val newDecisions = booleanPreferencesKey("new_decisions")
        val important = booleanPreferencesKey("important_scenarios")
        val patterns = stringPreferencesKey("important_patterns")
        val protect = booleanPreferencesKey("protect_own_ips")
        val protectedIps = stringPreferencesKey("protected_ips")
        /** Decisions on protected IPs already reported, so each is reported once. */
        fun reportedOwnIp(profile: String) = stringSetPreferencesKey("own_ip_reported:$profile")
        val daily = booleanPreferencesKey("daily_summary")
        val dailyHour = intPreferencesKey("daily_hour")
        val unreachable = booleanPreferencesKey("unreachable")
        val interval = intPreferencesKey("interval_minutes")
        val quiet = booleanPreferencesKey("quiet_hours")
        val quietStart = intPreferencesKey("quiet_start")
        val quietEnd = intPreferencesKey("quiet_end")
        val quietImportant = booleanPreferencesKey("quiet_keep_important")

        // Poll state is kept per LAPI profile.
        fun lastSeen(profile: String) = longPreferencesKey("last_seen_alert_id:$profile")
        fun lastSuccess(profile: String) = longPreferencesKey("last_success_millis:$profile")
        fun failures(profile: String) = intPreferencesKey("consecutive_failures:$profile")
        fun unreachableNotified(profile: String) = booleanPreferencesKey("unreachable_notified:$profile")
    }

    val settingsFlow: Flow<NotificationSettings> = context.notificationStore.data.map(::toSettings)

    suspend fun settings(): NotificationSettings = settingsFlow.first()

    suspend fun updateSettings(transform: (NotificationSettings) -> NotificationSettings): NotificationSettings {
        var result = NotificationSettings()
        context.notificationStore.edit { prefs ->
            val updated = transform(toSettings(prefs))
            prefs[Keys.newDecisions] = updated.newDecisions
            prefs[Keys.important] = updated.importantScenarios
            prefs[Keys.patterns] = updated.importantPatterns.joinToString(",")
            prefs[Keys.daily] = updated.dailySummary
            prefs[Keys.dailyHour] = updated.dailyHour.coerceIn(0, 23)
            prefs[Keys.unreachable] = updated.unreachable
            prefs[Keys.interval] = updated.intervalMinutes
            prefs[Keys.protect] = updated.protectOwnIps
            prefs[Keys.protectedIps] = updated.protectedIps.joinToString(",")
            prefs[Keys.quiet] = updated.quietHours
            prefs[Keys.quietStart] = updated.quietStart.coerceIn(0, 23)
            prefs[Keys.quietEnd] = updated.quietEnd.coerceIn(0, 23)
            prefs[Keys.quietImportant] = updated.quietKeepImportant
            result = updated
        }
        return result
    }

    fun stateFlow(profileId: String): Flow<PollState> = context.notificationStore.data.map { prefs ->
        PollState(
            lastSeenAlertId = prefs[Keys.lastSeen(profileId)] ?: -1,
            lastSuccessMillis = prefs[Keys.lastSuccess(profileId)] ?: 0,
            consecutiveFailures = prefs[Keys.failures(profileId)] ?: 0,
            unreachableNotified = prefs[Keys.unreachableNotified(profileId)] ?: false,
        )
    }

    suspend fun state(profileId: String): PollState = stateFlow(profileId).first()

    suspend fun saveState(profileId: String, state: PollState) {
        context.notificationStore.edit { prefs ->
            prefs[Keys.lastSeen(profileId)] = state.lastSeenAlertId
            prefs[Keys.lastSuccess(profileId)] = state.lastSuccessMillis
            prefs[Keys.failures(profileId)] = state.consecutiveFailures
            prefs[Keys.unreachableNotified(profileId)] = state.unreachableNotified
        }
    }

    /** For a new or removed profile: start over without replaying old alerts. */
    suspend fun resetState(profileId: String) {
        context.notificationStore.edit { prefs ->
            prefs.remove(Keys.lastSeen(profileId))
            prefs.remove(Keys.lastSuccess(profileId))
            prefs.remove(Keys.failures(profileId))
            prefs.remove(Keys.unreachableNotified(profileId))
            prefs.remove(Keys.reportedOwnIp(profileId))
        }
    }

    suspend fun reportedOwnIpDecisions(profileId: String): Set<String> =
        context.notificationStore.data.first()[Keys.reportedOwnIp(profileId)].orEmpty()

    /** Keeps only IDs that are still active, so the set doesn't grow forever. */
    suspend fun saveReportedOwnIpDecisions(profileId: String, ids: Set<String>) {
        context.notificationStore.edit { it[Keys.reportedOwnIp(profileId)] = ids }
    }

    private fun toSettings(prefs: Preferences) = NotificationSettings(
        newDecisions = prefs[Keys.newDecisions] ?: false,
        importantScenarios = prefs[Keys.important] ?: false,
        importantPatterns = prefs[Keys.patterns]
            ?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
            ?: NotificationSettings.DEFAULT_PATTERNS,
        dailySummary = prefs[Keys.daily] ?: false,
        dailyHour = prefs[Keys.dailyHour] ?: 20,
        unreachable = prefs[Keys.unreachable] ?: false,
        intervalMinutes = prefs[Keys.interval] ?: 15,
        protectOwnIps = prefs[Keys.protect] ?: false,
        protectedIps = prefs[Keys.protectedIps]
            ?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
            .orEmpty(),
        quietHours = prefs[Keys.quiet] ?: false,
        quietStart = prefs[Keys.quietStart] ?: 22,
        quietEnd = prefs[Keys.quietEnd] ?: 7,
        quietKeepImportant = prefs[Keys.quietImportant] ?: true,
    )
}
