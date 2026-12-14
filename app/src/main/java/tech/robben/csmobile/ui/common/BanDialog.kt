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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import tech.robben.csmobile.data.CrowdSecBackend
import kotlinx.coroutines.launch

// Go durations as the LAPI expects them (no "d" unit).
private val durations = listOf("1h" to "1h", "4h" to "4h", "1 day" to "24h", "7 days" to "168h", "30 days" to "720h")
private val types = listOf("ban", "captcha")

/**
 * Adds a manual decision like `cscli decisions add`: it first asks the LAPI whether an
 * allowlist covers the value and only overrides it after explicit confirmation.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BanDialog(
    backend: CrowdSecBackend,
    initialValue: String = "",
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var value by remember { mutableStateOf(initialValue) }
    var duration by remember { mutableStateOf("4h") }
    var type by remember { mutableStateOf("ban") }
    var reason by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var allowlistedBy by remember { mutableStateOf<String?>(null) }

    val valid = looksLikeIpOrRange(value.trim())

    fun submit(bypassAllowlist: Boolean) {
        busy = true
        error = null
        scope.launch {
            try {
                if (!bypassAllowlist) {
                    val match = backend.checkAllowlist(value)
                    if (match != null) {
                        allowlistedBy = match
                        return@launch
                    }
                }
                backend.addDecision(value, duration, type, reason)
                val label = durations.firstOrNull { it.second == duration }?.first ?: duration
                onDone("${type.replaceFirstChar(Char::uppercase)} for ${value.trim()} ($label) added")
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
            title = { Text("${value.trim()} is allowlisted") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Matched by: $blocked")
                    Text(
                        "Adding the decision anyway overrides the allowlist for this value.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = { submit(bypassAllowlist = true) }) { Text("Add anyway") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Add decision") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.trim() },
                    label = { Text("IP or range") },
                    placeholder = { Text("203.0.113.7 or 198.51.100.0/24") },
                    singleLine = true,
                    isError = value.isNotEmpty() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Duration", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    durations.forEach { (label, d) ->
                        FilterChip(selected = duration == d, onClick = { duration = d }, label = { Text(label) })
                    }
                }
                Text("Type", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    types.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t) })
                    }
                }
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Reason (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && valid, onClick = { submit(bypassAllowlist = false) }) { Text("Add") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}
