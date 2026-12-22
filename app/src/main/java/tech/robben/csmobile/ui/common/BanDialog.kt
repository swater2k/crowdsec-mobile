package tech.robben.csmobile.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tech.robben.csmobile.R
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.ui.lock.rememberActionGuard

// The LAPI does not accept "d" as a unit.
private val durations = listOf(
    R.string.duration_1h to "1h",
    R.string.duration_4h to "4h",
    R.string.duration_1d to "24h",
    R.string.duration_7d to "168h",
    R.string.duration_30d to "720h",
)
private val types = listOf("ban", "captcha")

/** Looks for the value in the allowlists first. The user must confirm to ignore an allowlist. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BanDialog(
    backend: CrowdSecBackend,
    initialValue: String = "",
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val guard = rememberActionGuard()
    val ownIps = rememberProtectedIps()
    var value by remember { mutableStateOf(initialValue) }
    var duration by remember { mutableStateOf("4h") }
    var type by remember { mutableStateOf("ban") }
    var reason by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var allowlistedBy by remember { mutableStateOf<String?>(null) }

    val valid = looksLikeIpOrRange(value.trim())
    val context = LocalContext.current

    fun submit(bypassAllowlist: Boolean) {
        busy = true
        error = null
        scope.launch {
            try {
                if (!guard.allow()) return@launch
                if (!bypassAllowlist) {
                    val match = backend.checkAllowlist(value)
                    if (match != null) {
                        allowlistedBy = match
                        return@launch
                    }
                }
                backend.addDecision(value, duration, type, reason)
                val label = durations.firstOrNull { it.second == duration }?.first?.let(context::getString) ?: duration
                onDone(context.getString(R.string.ban_added, type.replaceFirstChar(Char::uppercase), value.trim(), label))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    val blocked = allowlistedBy
    if (blocked != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) onDismiss() },
            title = { Text(stringResource(R.string.ban_allowlisted_title, value.trim())) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.ban_matched_by, blocked))
                    Text(
                        stringResource(R.string.ban_override_hint),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = { submit(bypassAllowlist = true) }) { Text(stringResource(R.string.ban_add_anyway)) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.ban_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.trim() },
                    label = { Text(stringResource(R.string.ban_value)) },
                    placeholder = { Text("203.0.113.7 · 198.51.100.0/24") },
                    singleLine = true,
                    isError = value.isNotEmpty() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (ownIps?.matches(value.trim()) == true) {
                    Text(
                        stringResource(R.string.ban_own_ip_warning),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(stringResource(R.string.ban_duration), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    durations.forEach { (label, d) ->
                        FilterChip(selected = duration == d, onClick = { duration = d }, label = { Text(stringResource(label)) })
                    }
                }
                Text(stringResource(R.string.ban_type), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    types.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t) })
                    }
                }
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text(stringResource(R.string.ban_reason)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && valid, onClick = { submit(bypassAllowlist = false) }) { Text(stringResource(R.string.ban_add)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
