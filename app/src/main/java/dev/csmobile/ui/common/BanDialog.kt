package dev.csmobile.ui.common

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
import dev.csmobile.data.ApiException
import dev.csmobile.data.CrowdSecApi
import kotlinx.coroutines.launch

private val durations = listOf("1h", "4h", "1d", "7d", "30d")
private val types = listOf("ban", "captcha")

/**
 * Adds a manual decision on all instances. Handles the Web UI's allowlist check (HTTP 409
 * `ALLOWLISTED`) by showing the matching allowlists and offering an explicit override.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BanDialog(
    api: CrowdSecApi,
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
    var allowlisted by remember { mutableStateOf<List<String>?>(null) }

    fun submit(bypass: Boolean) {
        busy = true
        error = null
        scope.launch {
            try {
                api.addDecision(value, duration, type, reason, bypassAllowlist = bypass)
                onDone("${type.replaceFirstChar(Char::uppercase)} for ${value.trim()} ($duration) added")
            } catch (e: ApiException) {
                if (e.code == "ALLOWLISTED") {
                    allowlisted = CrowdSecApi.allowlistReasons(e).ifEmpty { listOf(e.message ?: "") }
                } else {
                    error = e.message
                }
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    val blocked = allowlisted
    if (blocked != null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("${value.trim()} is allowlisted") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    blocked.forEach { Text("• $it") }
                    Text(
                        "Adding the decision anyway overrides the allowlist. The Web UI records this in its audit log.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = { submit(bypass = true) }) { Text("Add anyway") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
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
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Duration", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    durations.forEach { d ->
                        FilterChip(selected = duration == d, onClick = { duration = d }, label = { Text(d) })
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
            TextButton(enabled = !busy && value.isNotBlank(), onClick = { submit(bypass = false) }) {
                Text("Add")
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}
