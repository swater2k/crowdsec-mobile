package tech.robben.csmobile.notify

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import tech.robben.csmobile.CsApp
import tech.robben.csmobile.R

class UnbanReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        val decisionIds = intent.getLongArrayExtra(EXTRA_DECISION_IDS) ?: return
        val profileId = intent.getStringExtra(EXTRA_PROFILE) ?: return
        val value = intent.getStringExtra(EXTRA_VALUE) ?: "?"
        val app = context.applicationContext as CsApp
        val pending = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                // The user can set the lock after the app sent the notification.
                check(!app.container.store.lock().any) { context.getString(R.string.lock_no_unban_hint) }
                val profile = app.container.profiles.profile(profileId)
                    ?: error(context.getString(R.string.not_signed_in))
                val lapi = app.container.profiles.backendFor(profile)
                decisionIds.forEach { lapi.deleteDecision(it) }
                NotificationManagerCompat.from(context).cancel(notificationId)
                Notifier.simple(
                    context, notificationId,
                    context.getString(R.string.notif_unbanned_title, value),
                    context.getString(R.string.notif_unbanned_text),
                )
            } catch (e: Exception) {
                Notifier.simple(
                    context, notificationId,
                    context.getString(R.string.notif_unban_failed, value),
                    e.message ?: e.javaClass.simpleName,
                )
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val EXTRA_NOTIFICATION_ID = "notification_id"
        private const val EXTRA_DECISION_IDS = "decision_ids"
        private const val EXTRA_VALUE = "value"
        private const val EXTRA_PROFILE = "profile_id"

        fun pendingIntent(
            context: Context,
            profileId: String,
            notificationId: Int,
            decisionIds: LongArray,
            value: String,
        ): PendingIntent {
            val intent = Intent(context, UnbanReceiver::class.java).apply {
                putExtra(EXTRA_PROFILE, profileId)
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_DECISION_IDS, decisionIds)
                putExtra(EXTRA_VALUE, value)
            }
            return PendingIntent.getBroadcast(
                context, notificationId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
