package tech.robben.csmobile.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import kotlinx.coroutines.launch
import tech.robben.csmobile.CsApp
import tech.robben.csmobile.MainActivity
import tech.robben.csmobile.R
import tech.robben.csmobile.notify.Notifier
import tech.robben.csmobile.ui.countryFlag
import tech.robben.csmobile.ui.shortScenario
import tech.robben.csmobile.data.parseLapiTime
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// --- Overview --------------------------------------------------------------------------------

class OverviewWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetRepository.load(context)
        provideContent {
            // remember: a new Flow instance per recomposition would restart the collection.
            val flow = remember { WidgetRepository.flow(context) }
            val snapshot by flow.collectAsState(initial)
            GlanceTheme { OverviewContent(snapshot) }
        }
    }
}

class OverviewWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = OverviewWidget()
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetLifecycle.enabled(context)
    }
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetLifecycle.disabled(context)
    }
}

@Composable
private fun OverviewContent(s: WidgetSnapshot?) {
    WidgetFrame(clickToOpen = true) {
        Header(s?.profileLabel ?: "CrowdSec")
        Spacer(GlanceModifier.height(8.dp))
        when {
            s == null -> Hint(str(R.string.widget_loading))
            !s.signedIn -> Hint(str(R.string.widget_sign_in))
            s.updatedAtMillis == 0L -> Hint(s.error ?: str(R.string.widget_loading))
            else -> {
                Row(GlanceModifier.fillMaxWidth()) {
                    // Gap between the columns, so longer labels (English) don't run together.
                    Metric(
                        value = "${s.activeDecisions}",
                        label = str(R.string.widget_active_decisions),
                        modifier = GlanceModifier.defaultWeight().padding(end = 8.dp),
                    )
                    Metric(
                        value = if (s.truncated) "${s.alerts24h}+" else "${s.alerts24h}",
                        label = str(R.string.widget_alerts_24h),
                        modifier = GlanceModifier.defaultWeight(),
                    )
                }
                Spacer(GlanceModifier.height(6.dp))
                s.topScenario?.let { SmallText(str(R.string.widget_top, shortScenario(it))) }
                Footer(s)
            }
        }
    }
}

@Composable
private fun Metric(value: String, label: String, modifier: GlanceModifier) {
    Column(modifier) {
        Text(
            value,
            style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 28.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
        // Up to two lines: on narrow widgets the label wraps instead of spilling into the next column.
        SmallText(label, maxLines = 2)
    }
}

// --- Latest alerts ---------------------------------------------------------------------------

class LatestAlertsWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetRepository.load(context)
        provideContent {
            // remember: a new Flow instance per recomposition would restart the collection.
            val flow = remember { WidgetRepository.flow(context) }
            val snapshot by flow.collectAsState(initial)
            GlanceTheme { LatestAlertsContent(snapshot) }
        }
    }
}

class LatestAlertsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LatestAlertsWidget()
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetLifecycle.enabled(context)
    }
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetLifecycle.disabled(context)
    }
}

@Composable
private fun LatestAlertsContent(s: WidgetSnapshot?) {
    val context = LocalContext.current
    WidgetFrame(clickToOpen = false) {
        Header(listOfNotNull(str(R.string.widget_latest_title), s?.profileLabel).joinToString(" · "))
        Spacer(GlanceModifier.height(6.dp))
        when {
            s == null -> Hint(str(R.string.widget_loading))
            !s.signedIn -> Hint(str(R.string.widget_sign_in))
            s.updatedAtMillis == 0L -> Hint(s.error ?: str(R.string.widget_loading))
            s.latest.isEmpty() -> {
                Hint(str(R.string.widget_no_alerts))
                Footer(s)
            }
            else -> {
                LazyColumn(GlanceModifier.defaultWeight().fillMaxWidth()) {
                    items(s.latest, itemId = { it.id }) { alert ->
                        Column(
                            GlanceModifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clickable(actionStartActivity(openAlertIntent(context, alert.id, s.profileId))),
                        ) {
                            Text(
                                "${countryFlag(alert.country)} ${alert.value}".trim(),
                                style = TextStyle(
                                    color = GlanceTheme.colors.onSurface,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                maxLines = 1,
                            )
                            SmallText(listOfNotNull(shortScenario(alert.scenario), clockTime(alert.createdAt)).joinToString(" · "))
                        }
                    }
                }
                Footer(s)
            }
        }
    }
}

private fun openAlertIntent(context: Context, alertId: Long, profileId: String?): Intent =
    Intent(context, MainActivity::class.java)
        // Unique data so each row gets its own PendingIntent.
        .setData(Uri.parse("lapimobile://alert/${profileId.orEmpty()}/$alertId"))
        .putExtra(Notifier.EXTRA_ALERT_ID, alertId)
        .putExtra(Notifier.EXTRA_PROFILE_ID, profileId)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

// --- Shared building blocks ------------------------------------------------------------------

@Composable
private fun WidgetFrame(clickToOpen: Boolean, content: @Composable ColumnScope.() -> Unit) {
    var modifier = GlanceModifier
        .fillMaxSize()
        .appWidgetBackground()
        .background(GlanceTheme.colors.widgetBackground)
        .cornerRadius(16.dp)
        .padding(12.dp)
    if (clickToOpen) modifier = modifier.clickable(actionStartActivity<MainActivity>())
    Column(modifier = modifier, content = content)
}

@Composable
private fun Header(title: String) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Image(
            provider = ImageProvider(R.drawable.ic_stat_shield),
            contentDescription = null,
            modifier = GlanceModifier.size(16.dp),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
        )
        Spacer(GlanceModifier.width(6.dp))
        Text(
            title,
            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        Image(
            provider = ImageProvider(R.drawable.ic_refresh),
            contentDescription = str(R.string.widget_refresh),
            modifier = GlanceModifier.size(22.dp).clickable(actionRunCallback<RefreshAction>()),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
        )
    }
}

@Composable
private fun Footer(s: WidgetSnapshot) {
    val error = s.error
    if (error != null) {
        Text(
            "⚠ $error",
            style = TextStyle(color = GlanceTheme.colors.error, fontSize = 11.sp),
            maxLines = 1,
        )
    }
    if (s.isRefreshing()) {
        SmallText(str(R.string.widget_refreshing))
    } else {
        SmallText(str(R.string.widget_updated, clockTime(Instant.ofEpochMilli(s.updatedAtMillis).toString(), withSeconds = true) ?: "–"))
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp))
}

@Composable
private fun SmallText(text: String, maxLines: Int = 1) {
    Text(text, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp), maxLines = maxLines)
}

/** Glance has no stringResource(); read texts through the widget's context. */
@Composable
private fun str(@StringRes id: Int, vararg args: Any): String = LocalContext.current.getString(id, *args)

/** "14:05" for today, otherwise the short local date. */
private fun clockTime(iso: String?, withSeconds: Boolean = false): String? {
    val instant = parseLapiTime(iso) ?: return null
    val local = instant.atZone(ZoneId.systemDefault())
    val pattern = if (withSeconds) "HH:mm:ss" else "HH:mm"
    return if (local.toLocalDate() == LocalDate.now()) local.format(DateTimeFormatter.ofPattern(pattern))
    else local.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT))
}

// --- Actions & lifecycle ---------------------------------------------------------------------

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        WidgetRepository.requestRefresh(context)
    }
}

/** Starts background refreshes with the first widget and stops them with the last one. */
object WidgetLifecycle {
    fun enabled(context: Context) {
        WidgetScheduler.schedule(context)
        WidgetScheduler.refreshNow(context)
    }

    fun disabled(context: Context) {
        val app = context.applicationContext as CsApp
        app.container.appScope.launch {
            if (!WidgetRepository.hasWidgets(context)) WidgetScheduler.cancel(context)
        }
    }
}
