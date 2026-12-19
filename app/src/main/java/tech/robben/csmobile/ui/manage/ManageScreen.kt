package tech.robben.csmobile.ui.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import tech.robben.csmobile.ui.common.looksLikeIpOrRange
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import tech.robben.csmobile.R

/** Entry point for the admin views that don't fit the three main tabs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageScreen(onOpenAllowlists: () -> Unit, onOpenComponents: () -> Unit, onLookupIp: (String) -> Unit) {
    var lookup by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.manage_title)) })
        Entry(
            icon = Icons.Filled.Search,
            title = stringResource(R.string.manage_lookup),
            description = stringResource(R.string.manage_lookup_desc),
            onClick = { lookup = true },
        )
        HorizontalDivider()
        Entry(
            icon = Icons.AutoMirrored.Filled.List,
            title = stringResource(R.string.manage_allowlists),
            description = stringResource(R.string.manage_allowlists_desc),
            onClick = onOpenAllowlists,
        )
        HorizontalDivider()
        Entry(
            icon = Icons.Filled.Info,
            title = stringResource(R.string.manage_components),
            description = stringResource(R.string.manage_components_desc),
            onClick = onOpenComponents,
        )
        HorizontalDivider()
    }

    if (lookup) {
        LookupDialog(
            onDismiss = { lookup = false },
            onOpen = { value ->
                lookup = false
                onLookupIp(value)
            },
        )
    }
}

@Composable
private fun LookupDialog(onDismiss: () -> Unit, onOpen: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    val trimmed = value.trim()
    val valid = looksLikeIpOrRange(trimmed)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manage_lookup)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(stringResource(R.string.ban_value)) },
                placeholder = { Text("203.0.113.7 · 198.51.100.0/24") },
                singleLine = true,
                isError = trimmed.isNotEmpty() && !valid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (valid) onOpen(trimmed) }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onOpen(trimmed) }) { Text(stringResource(R.string.manage_lookup_open)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Entry(icon: ImageVector, title: String, description: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        leadingContent = { Icon(icon, contentDescription = null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
