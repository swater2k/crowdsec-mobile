package tech.robben.csmobile.notify

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import tech.robben.csmobile.MainActivity
import tech.robben.csmobile.R
import tech.robben.csmobile.data.ActiveDecision
import tech.robben.csmobile.data.DashboardStats
import tech.robben.csmobile.data.LapiAlert
import tech.robben.csmobile.ui.countryFlag
import tech.robben.csmobile.ui.shortScenario

/** Builds and posts all notifications of the app. */
object Notifier {

    const val CHANNEL_IMPORTANT = "important"
    const val CHANNEL_DECISIONS = "decisions"
    const val CHANNEL_DAILY = "daily"
    const val CHANNEL_CONNECTION = "connection"
    const val CHANNEL_OWN_IP = "own_ip"

    const val EXTRA_ALERT_ID = "tech.robben.csmobile.ALERT_ID"
    const val EXTRA_OPEN_DECISIONS = "tech.robben.csmobile.OPEN_DECISIONS"
    const val EXTRA_PROFILE_ID = "tech.robben.csmobile.PROFILE_ID"

    /**
     * Which LAPI profile a notification belongs to; [label] is shown only with several profiles.
     * [allowUnban] is false while the app lock is on: unbanning then needs the app.
     */
    data class Origin(val profileId: String, val label: String?, val allowUnban: Boolean = true)

    private const val ID_CONNECTION = 2
    /** Keeps own-IP notifications apart from alert notifications of the same profile. */
    private const val OWN_IP_OFFSET = 500_000_000L
    private const val ID_DAILY = 3
    private const val ID_TEST = 4
    private const val GROUP_DECISIONS = "decisions"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_IMPORTANT, context.getString(R.string.channel_important), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = context.getString(R.string.channel_important_desc) },
                NotificationChannel(CHANNEL_DECISIONS, context.getString(R.string.channel_decisions), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = context.getString(R.string.channel_decisions_desc) },
                NotificationChannel(CHANNEL_DAILY, context.getString(R.string.channel_daily), NotificationManager.IMPORTANCE_LOW)
                    .apply { description = context.getString(R.string.channel_daily_desc) },
                NotificationChannel(CHANNEL_OWN_IP, context.getString(R.string.channel_own_ip), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = context.getString(R.string.channel_own_ip_desc) },
                NotificationChannel(CHANNEL_CONNECTION, context.getString(R.string.channel_connection), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = context.getString(R.string.channel_connection_desc) },
            )
        )
    }

    fun canNotify(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    // --- Individual notifications ------------------------------------------------------------

    fun important(context: Context, alert: LapiAlert, origin: Origin, silent: Boolean = false) {
        val notificationId = idFor(origin, alert.id)
        val source = alert.source
        val target = listOfNotNull(
            "${countryFlag(source?.cn)} ${source?.display ?: "?"}".trim(),
            source?.asName?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        val active = alert.activeDecisions().filterNot { it.isFromCommunityLists }
        val decisionText = active.firstOrNull()?.let { "${it.type ?: "ban"} ${it.duration?.let(::roundDuration) ?: ""}".trim() }

        val builder = base(context, CHANNEL_IMPORTANT)
            .setContentTitle(shortScenario(alert.scenario))
            .setContentText(listOfNotNull(target, decisionText).joinToString(" – "))
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    listOfNotNull(
                        target,
                        alert.scenario,
                        decisionText?.let { context.getString(R.string.notif_decision, it) },
                        alert.machineId?.let { context.getString(R.string.notif_agent, it) },
                    ).joinToString("\n")
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setSubText(origin.label)
            .setContentIntent(openApp(context, notificationId, origin) { putExtra(EXTRA_ALERT_ID, alert.id) })
            .setSilent(silent)

        if (active.isNotEmpty() && origin.allowUnban) {
            builder.addAction(
                0, context.getString(R.string.notif_unban),
                UnbanReceiver.pendingIntent(
                    context = context,
                    profileId = origin.profileId,
                    notificationId = notificationId,
                    decisionIds = active.map { it.id }.toLongArray(),
                    value = source?.display ?: "?",
                ),
            )
        }
        post(context, notificationId, builder)
    }

    /** A decision hit one of the user's protected IPs. */
    fun ownIpBlocked(context: Context, item: ActiveDecision, origin: Origin) {
        val d = item.decision
        val notificationId = idFor(origin, OWN_IP_OFFSET + d.id)
        val value = d.value ?: "?"
        val details = listOfNotNull(
            "${d.type ?: "ban"} ${d.duration?.let(::roundDuration) ?: ""}".trim(),
            shortScenario(d.scenario),
            item.alert.machineId?.let { context.getString(R.string.notif_agent, it) },
        ).joinToString(" · ")

        val builder = base(context, CHANNEL_OWN_IP)
            .setContentTitle(context.getString(R.string.notif_own_ip_title, value))
            .setContentText(details)
            .setStyle(NotificationCompat.BigTextStyle().bigText(details + "\n" + context.getString(R.string.notif_own_ip_hint)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setSubText(origin.label)
            .setContentIntent(openApp(context, notificationId, origin) { putExtra(EXTRA_ALERT_ID, item.alert.id) })

        if (origin.allowUnban) {
            builder.addAction(
                0, context.getString(R.string.notif_unban),
                UnbanReceiver.pendingIntent(
                    context = context,
                    profileId = origin.profileId,
                    notificationId = notificationId,
                    decisionIds = longArrayOf(d.id),
                    value = value,
                ),
            )
        }
        post(context, notificationId, builder)
    }

    fun newDecisions(context: Context, alerts: List<LapiAlert>, origin: Origin, silent: Boolean = false) {
        if (alerts.isEmpty()) return
        val count = alerts.size
        val lines = alerts.take(6).map {
            "${countryFlag(it.source?.cn)} ${it.source?.display ?: "?"} · ${shortScenario(it.scenario)}".trim()
        }
        val topScenarios = alerts.groupingBy { shortScenario(it.scenario) }.eachCount()
            .entries.sortedByDescending { it.value }.take(3)
            .joinToString(", ") { "${it.key} ×${it.value}" }

        val style = NotificationCompat.InboxStyle().setSummaryText(if (count > lines.size) context.getString(R.string.notif_more, count - lines.size) else null)
        lines.forEach(style::addLine)

        val notificationId = (System.currentTimeMillis() / 1000 % Int.MAX_VALUE).toInt()
        val builder = base(context, CHANNEL_DECISIONS)
            .setContentTitle(context.resources.getQuantityString(R.plurals.notif_new_decisions, count, count))
            .setContentText(topScenarios)
            .setStyle(style)
            .setGroup(GROUP_DECISIONS)
            .setSubText(origin.label)
            .setContentIntent(openApp(context, notificationId, origin) { putExtra(EXTRA_OPEN_DECISIONS, true) })
            .setSilent(silent)
        post(context, notificationId, builder)
    }

    fun dailySummary(context: Context, stats: DashboardStats, origin: Origin) {
        val notificationId = perProfileId(ID_DAILY, origin)
        val headline = context.getString(
            R.string.notif_daily_headline,
            if (stats.truncated) "${stats.alerts}+" else "${stats.alerts}",
            stats.activeDecisions,
        )
        val details = buildList {
            add(headline)
            if (stats.manualDecisions > 0) add(context.getString(R.string.notif_daily_manual, stats.manualDecisions))
            if (stats.topScenarios.isNotEmpty()) {
                add(context.getString(R.string.notif_daily_top_scenarios, stats.topScenarios.take(3).joinToString(", ") { "${shortScenario(it.label)} ×${it.count}" }))
            }
            if (stats.topCountries.isNotEmpty()) {
                add(context.getString(R.string.notif_daily_top_countries, stats.topCountries.take(3).joinToString(", ") { "${countryFlag(it.extra)} ${it.label} ×${it.count}".trim() }))
            }
        }
        val builder = base(context, CHANNEL_DAILY)
            .setContentTitle(context.getString(R.string.notif_daily_title))
            .setContentText(headline)
            .setStyle(NotificationCompat.BigTextStyle().bigText(details.joinToString("\n")))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSubText(origin.label)
            .setContentIntent(openApp(context, notificationId, origin) {})
        post(context, notificationId, builder)
    }

    fun unreachable(context: Context, failures: Int, reason: String?, origin: Origin, silent: Boolean = false) {
        val notificationId = perProfileId(ID_CONNECTION, origin)
        val builder = base(context, CHANNEL_CONNECTION)
            .setContentTitle(context.getString(R.string.notif_unreachable_title))
            .setContentText(context.getString(R.string.notif_unreachable_text, failures))
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    listOfNotNull(context.getString(R.string.notif_unreachable_text, failures), reason).joinToString("\n")
                )
            )
            .setOnlyAlertOnce(true)
            .setSilent(silent)
            .setSubText(origin.label)
            .setContentIntent(openApp(context, notificationId, origin) {})
        post(context, notificationId, builder)
    }

    fun reachableAgain(context: Context, origin: Origin, silent: Boolean = false) {
        val notificationId = perProfileId(ID_CONNECTION, origin)
        val builder = base(context, CHANNEL_CONNECTION)
            .setContentTitle(context.getString(R.string.notif_reachable_title))
            .setContentText(context.getString(R.string.notif_reachable_text))
            .setTimeoutAfter(6 * 60 * 60 * 1000L)
            .setSilent(silent)
            .setSubText(origin.label)
            .setContentIntent(openApp(context, notificationId, origin) {})
        post(context, notificationId, builder)
    }

    fun test(context: Context) {
        val builder = base(context, CHANNEL_IMPORTANT)
            .setContentTitle(context.getString(R.string.notif_test_title))
            .setContentText(context.getString(R.string.notif_test_text))
            .setContentIntent(openApp(context, ID_TEST, null) {})
        post(context, ID_TEST, builder)
    }

    fun simple(context: Context, notificationId: Int, title: String, text: String) {
        post(
            context, notificationId,
            base(context, CHANNEL_IMPORTANT).setContentTitle(title).setContentText(text).setTimeoutAfter(60 * 60 * 1000L),
        )
    }

    // --- Helpers -----------------------------------------------------------------------------

    private fun base(context: Context, channel: String) =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setAutoCancel(true)
            // Lock screen shows only "LAPI Mobile – contents hidden".
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

    private fun openApp(context: Context, requestCode: Int, origin: Origin?, extras: Intent.() -> Unit): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            origin?.let { putExtra(EXTRA_PROFILE_ID, it.profileId) }
            extras()
        }
        return PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    @SuppressLint("MissingPermission") // checked via areNotificationsEnabled()
    private fun post(context: Context, id: Int, builder: NotificationCompat.Builder) {
        if (!canNotify(context)) return
        try {
            NotificationManagerCompat.from(context).notify(id, builder.build())
        } catch (_: SecurityException) {
            // Permission revoked in the meantime – nothing to do.
        }
    }

    /** Stable notification ID per alert, away from the fixed IDs above. */
    fun idFor(origin: Origin, alertId: Long): Int =
        (1000 + Math.floorMod(origin.profileId.hashCode().toLong() * 7919 + alertId, 1_000_000_000L)).toInt()

    /** Fixed notification per profile (daily summary, connection), away from alert IDs. */
    private fun perProfileId(base: Int, origin: Origin): Int =
        -(base * 100_000 + Math.floorMod(origin.profileId.hashCode(), 100_000))

    /** "3h59m58.123s" -> "4h" */
    private fun roundDuration(goDuration: String): String {
        val hours = Regex("""(\d+)h""").find(goDuration)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val minutes = Regex("""(\d+)m(?!s)""").find(goDuration)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val totalMinutes = hours * 60 + minutes + 1
        return when {
            totalMinutes >= 48 * 60 -> "${(totalMinutes + 720) / 1440}d"
            totalMinutes >= 60 -> "${(totalMinutes + 30) / 60}h"
            else -> "${totalMinutes}m"
        }
    }
}
