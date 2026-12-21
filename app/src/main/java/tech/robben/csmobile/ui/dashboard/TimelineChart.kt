package tech.robben.csmobile.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tech.robben.csmobile.R
import tech.robben.csmobile.data.StatsWindow
import tech.robben.csmobile.data.TimeBucket
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Bar chart of alerts over time. Tap or drag across the bars to read one bucket;
 * without a selection the card shows the busiest bucket.
 */
@Composable
fun TimelineChart(window: StatsWindow, buckets: List<TimeBucket>, modifier: Modifier = Modifier) {
    if (buckets.isEmpty()) return
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val hourly = window == StatsWindow.DAY
    val formatter = remember(locale, hourly) {
        val skeleton = if (hourly) "Hm" else "EEEdM"
        DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale)
            .withZone(ZoneId.systemDefault())
    }
    // Keyed to the data, so a new window or refresh clears the selection.
    var selected by remember(buckets) { mutableStateOf<Int?>(null) }
    val max = buckets.maxOf { it.count }
    val total = buckets.sumOf { it.count }
    val peak = buckets.indices.maxByOrNull { buckets[it].count } ?: 0

    val barColor = MaterialTheme.colorScheme.primary
    val selectedColor = MaterialTheme.colorScheme.tertiary
    val emptyColor = MaterialTheme.colorScheme.outlineVariant

    val shown = selected ?: peak
    val headline = buckets[shown].let { b ->
        val n = pluralStringResource(R.plurals.chart_alerts, b.count, b.count)
        if (selected == null) stringResource(R.string.chart_peak, formatter.format(b.start), n)
        else "${formatter.format(b.start)}: $n"
    }
    val description = stringResource(R.string.chart_description, total, stringResource(window.labelRes))

    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (hourly) R.string.chart_title_hourly else R.string.chart_title_daily),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (max == 0) stringResource(R.string.chart_none) else headline,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .semantics { contentDescription = description }
                    .pointerInput(buckets) {
                        fun pick(x: Float) {
                            val i = (x / size.width * buckets.size).toInt().coerceIn(0, buckets.lastIndex)
                            selected = i
                        }
                        detectTapGestures { pick(it.x) }
                    }
                    .pointerInput(buckets) {
                        detectHorizontalDragGestures { change, _ ->
                            val i = (change.position.x / size.width * buckets.size).toInt().coerceIn(0, buckets.lastIndex)
                            selected = i
                        }
                    },
            ) {
                val slot = size.width / buckets.size
                val gap = (slot * 0.2f).coerceAtMost(6.dp.toPx())
                val barWidth = slot - gap
                val minBar = 2.dp.toPx()
                val radius = CornerRadius((barWidth / 4).coerceAtMost(4.dp.toPx()))
                buckets.forEachIndexed { i, b ->
                    val h = if (max == 0 || b.count == 0) minBar else (b.count.toFloat() / max * size.height).coerceAtLeast(minBar)
                    val color = when {
                        b.count == 0 -> emptyColor
                        i == selected -> selectedColor
                        else -> barColor
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(i * slot + gap / 2, size.height - h),
                        size = Size(barWidth, h),
                        cornerRadius = radius,
                    )
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Text(
                    formatter.format(buckets.first().start),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.chart_max, max),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatter.format(buckets.last().start),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
