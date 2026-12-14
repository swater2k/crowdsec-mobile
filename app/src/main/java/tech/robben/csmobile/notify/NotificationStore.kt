package tech.robben.csmobile.notify

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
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
) {
    val pollingNeeded: Boolean get() = newDecisions || importantScenarios || unreachable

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
        val daily = booleanPreferencesKey("daily_summary")
        val dailyHour = intPreferencesKey("daily_hour")
        val unreachable = booleanPreferencesKey("unreachable")
        val interval = intPreferencesKey("interval_minutes")

        val lastSeen = longPreferencesKey("last_seen_alert_id")
        val lastSuccess = longPreferencesKey("last_success_millis")
        val failures = intPreferencesKey("consecutive_failures")
        val unreachableNotified = booleanPreferencesKey("unreachable_notified")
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
            result = updated
        }
        return result
    }

    val stateFlow: Flow<PollState> = context.notificationStore.data.map { prefs ->
        PollState(
            lastSeenAlertId = prefs[Keys.lastSeen] ?: -1,
            lastSuccessMillis = prefs[Keys.lastSuccess] ?: 0,
            consecutiveFailures = prefs[Keys.failures] ?: 0,
            unreachableNotified = prefs[Keys.unreachableNotified] ?: false,
        )
    }

    suspend fun state(): PollState = stateFlow.first()

    suspend fun saveState(state: PollState) {
        context.notificationStore.edit { prefs ->
            prefs[Keys.lastSeen] = state.lastSeenAlertId
            prefs[Keys.lastSuccess] = state.lastSuccessMillis
            prefs[Keys.failures] = state.consecutiveFailures
            prefs[Keys.unreachableNotified] = state.unreachableNotified
        }
    }

    /** After sign-out or a server change, start over without flooding the user. */
    suspend fun resetState() = saveState(PollState())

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
    )
}
