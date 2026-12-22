package tech.robben.csmobile.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tech.robben.csmobile.R
import tech.robben.csmobile.data.ActiveDecision
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.ui.lock.rememberActionGuard
import tech.robben.csmobile.ui.relativeTimeInline

/** LAPI duration and its label. */
private val EXTEND_OPTIONS = listOf(
    "4h" to R.string.extend_4h,
    "24h" to R.string.extend_24h,
    "168h" to R.string.extend_7d,
    "720h" to R.string.extend_30d,
)

/**
 * Sets a new duration (from now) for an active decision. Asks for the app lock first,
 * if it is on for changes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExtendDialog(
    backend: CrowdSecBackend,
    item: ActiveDecision,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val guard = rememberActionGuard()
    var duration by remember { mutableStateOf("24h") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val d = item.decision

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.extend_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    listOfNotNull(
                        d.value,
                        d.until?.let { stringResource(R.string.decision_expires, relativeTimeInline(it)) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(stringResource(R.string.extend_new_duration), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EXTEND_OPTIONS.forEach { (value, label) ->
                        FilterChip(
                            selected = duration == value,
                            onClick = { duration = value },
                            enabled = !busy,
                            label = { Text(stringResource(label)) },
                        )
                    }
                }
                Text(
                    stringResource(R.string.extend_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        if (!guard.allow()) return@launch
                        busy = true
                        error = null
                        try {
                            backend.extendDecision(item, duration)
                            val label = context.getString(EXTEND_OPTIONS.first { it.first == duration }.second)
                            onDone(context.getString(R.string.extend_done, d.value.orEmpty(), label))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: context.getString(R.string.extend_failed)
                        } finally {
                            busy = false
                        }
                    }
                },
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.extend_confirm))
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
