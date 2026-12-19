package tech.robben.csmobile.ui.profiles

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tech.robben.csmobile.AppContainer
import tech.robben.csmobile.R
import tech.robben.csmobile.data.LapiProfile
import tech.robben.csmobile.ui.lock.rememberActionGuard

/** List, switch, edit and remove LAPI profiles. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilesScreen(container: AppContainer, onAdd: () -> Unit, onBack: () -> Unit) {
    val manager = container.profiles
    val profiles by manager.profiles.collectAsStateWithLifecycle()
    val active by manager.active.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val guard = rememberActionGuard()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var editing by remember { mutableStateOf<LapiProfile?>(null) }
    var removing by remember { mutableStateOf<LapiProfile?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.profiles_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.profiles_add))
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            items(profiles, key = { it.id }) { profile ->
                ListItem(
                    headlineContent = { Text(profile.name) },
                    supportingContent = { Text("${profile.machineId} @ ${profile.host}") },
                    leadingContent = {
                        RadioButton(
                            selected = profile.id == active?.id,
                            onClick = { scope.launch { manager.setActive(profile.id) } },
                        )
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { editing = profile }) {
                                Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.profiles_edit))
                            }
                            IconButton(onClick = { removing = profile }) {
                                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.profiles_remove))
                            }
                        }
                    },
                    modifier = Modifier.clickable { scope.launch { manager.setActive(profile.id) } },
                )
                HorizontalDivider()
            }
        }
    }

    editing?.let { profile ->
        EditProfileDialog(
            profile = profile,
            onDismiss = { editing = null },
            onSave = { updated ->
                if (!guard.allow()) return@EditProfileDialog
                manager.update(updated)
                editing = null
                snackbar.showSnackbar(context.getString(R.string.profiles_saved))
            },
        )
    }

    removing?.let { profile ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.profiles_remove)) },
            text = { Text(stringResource(R.string.profiles_remove_confirm, profile.name)) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch {
                        if (!guard.allow()) return@launch
                        manager.remove(profile.id)
                        container.onProfileRemoved(profile.id, manager.profiles.value.size)
                    }
                }) { Text(stringResource(R.string.profiles_remove)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Edits name and credentials; new credentials are checked against the LAPI before saving. */
@Composable
private fun EditProfileDialog(
    profile: LapiProfile,
    onDismiss: () -> Unit,
    onSave: suspend (LapiProfile) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(profile.name) }
    var url by remember { mutableStateOf(profile.url) }
    var machineId by remember { mutableStateOf(profile.machineId) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.profiles_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(stringResource(R.string.profiles_name)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url, onValueChange = { url = it },
                    label = { Text(stringResource(R.string.login_url)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = machineId, onValueChange = { machineId = it },
                    label = { Text(stringResource(R.string.login_machine_id)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    label = { Text(stringResource(R.string.login_password)) },
                    supportingText = { Text(stringResource(R.string.profiles_password_keep)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && name.isNotBlank() && url.isNotBlank() && machineId.isNotBlank(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            onSave(
                                profile.copy(
                                    name = name.trim(),
                                    url = url.trim().trimEnd('/').removeSuffix("/v1"),
                                    machineId = machineId.trim(),
                                    password = password.ifEmpty { profile.password },
                                )
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: e.javaClass.simpleName
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.profiles_save)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
