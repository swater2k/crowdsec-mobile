package tech.robben.csmobile.ui.alerts

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tech.robben.csmobile.R
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.data.LapiAlert
import tech.robben.csmobile.data.LapiDecision
import tech.robben.csmobile.data.UntrustedIpException
import tech.robben.csmobile.ui.absoluteTime
import tech.robben.csmobile.ui.common.BanDialog
import tech.robben.csmobile.ui.common.CenteredProgress
import tech.robben.csmobile.ui.common.ErrorState
import tech.robben.csmobile.ui.common.LabeledValue
import tech.robben.csmobile.ui.common.Load
import tech.robben.csmobile.ui.common.Pill
import tech.robben.csmobile.ui.countryFlag
import tech.robben.csmobile.ui.lock.rememberActionGuard
import tech.robben.csmobile.ui.relativeTimeInline

class AlertDetailViewModel(
    private val backend: CrowdSecBackend,
    private val id: Long,
) : ViewModel() {
    var state by mutableStateOf<Load<LapiAlert>>(Load.Loading)
        private set

    init { load() }

    fun load() {
        state = Load.Loading
        viewModelScope.launch {
            state = try {
                Load.Ok(backend.alert(id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertDetailScreen(backend: CrowdSecBackend, id: Long, onBack: () -> Unit, onOpenIp: (String) -> Unit) {
    val vm: AlertDetailViewModel = viewModel(key = "alert:$id") { AlertDetailViewModel(backend, id) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val guard = rememberActionGuard()
    var banTarget by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDeleteAll by remember { mutableStateOf<Boolean?>(null) }
    var deleteError by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val context = LocalContext.current

    val alert = when (val s = vm.state) {
        is Load.Ok -> s.value
        else -> null
    }
    val src = alert?.source
    val banValue = if (src != null && src.display != "?" && src.scope.isIpOrRangeScope()) src.display else null

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.alert_title, id.toString())) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (alert != null) {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.alert_delete)) },
                                onClick = { menuOpen = false; confirmDeleteAll = false },
                            )
                            if (banValue != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.alert_delete_all, banValue)) },
                                    onClick = { menuOpen = false; confirmDeleteAll = true },
                                )
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (banValue != null) {
                ExtendedFloatingActionButton(
                    onClick = { banTarget = banValue },
                    icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    text = { Text(stringResource(R.string.alert_ban_source)) },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when (val s = vm.state) {
            Load.Loading -> CenteredProgress()
            is Load.Failed -> ErrorState(s.message) { vm.load() }
            is Load.Ok -> AlertDetailContent(s.value, banValue, onOpenIp, Modifier.padding(padding))
        }
    }

    confirmDeleteAll?.let { all ->
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = null },
            text = {
                Text(
                    if (all) stringResource(R.string.alert_delete_all_confirm, banValue.orEmpty())
                    else stringResource(R.string.alert_delete_confirm, id.toString())
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteAll = null
                    scope.launch {
                        try {
                            if (!guard.allow()) return@launch
                            val message = if (all) {
                                val n = backend.deleteAlerts(banValue.orEmpty())
                                context.resources.getQuantityString(R.plurals.alerts_deleted, n, n)
                            } else {
                                backend.deleteAlert(id)
                                context.getString(R.string.alert_deleted)
                            }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            onBack()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            deleteError = (e is UntrustedIpException) to (e.message ?: e.javaClass.simpleName)
                        }
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    deleteError?.let { (untrusted, message) ->
        AlertDialog(
            onDismissRequest = { deleteError = null },
            title = if (untrusted) {
                { Text(stringResource(R.string.untrusted_title)) }
            } else null,
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { deleteError = null }) { Text(stringResource(R.string.ok)) } },
        )
    }

    banTarget?.let { target ->
        BanDialog(
            backend = backend,
            initialValue = target,
            onDismiss = { banTarget = null },
            onDone = { message ->
                banTarget = null
                vm.load()
                scope.launch { snackbar.showSnackbar(message) }
            },
        )
    }
}

private fun String?.isIpOrRangeScope(): Boolean =
    this == null || equals("ip", ignoreCase = true) || equals("range", ignoreCase = true)

@Composable
private fun AlertDetailContent(
    alert: LapiAlert,
    ipValue: String?,
    onOpenIp: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(alert.scenario ?: stringResource(R.string.alert_unknown_scenario), style = MaterialTheme.typography.titleLarge)
        alert.message?.takeIf { it != alert.scenario }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.alert_source), style = MaterialTheme.typography.titleMedium)
                val src = alert.source
                LabeledValue(stringResource(R.string.label_value), src?.display, mono = true)
                LabeledValue(stringResource(R.string.label_scope), src?.scope)
                LabeledValue(stringResource(R.string.label_country), src?.cn?.takeIf { it.isNotBlank() }?.let { "${countryFlag(it)} $it" })
                LabeledValue(
                    stringResource(R.string.label_as),
                    listOfNotNull(
                        src?.asNumber?.takeIf { it.isNotBlank() }?.let { "AS$it" },
                        src?.asName?.takeIf { it.isNotBlank() },
                    ).joinToString(" ").ifBlank { null },
                )
                if (ipValue != null) {
                    TextButton(onClick = { onOpenIp(ipValue) }) { Text(stringResource(R.string.ip_open_profile)) }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.alert_details), style = MaterialTheme.typography.titleMedium)
                LabeledValue(stringResource(R.string.label_created), "${absoluteTime(alert.createdAt)} (${relativeTimeInline(alert.createdAt)})")
                LabeledValue(stringResource(R.string.label_machine), alert.machineId)
                LabeledValue(stringResource(R.string.label_events), alert.eventsCount?.toString())
                LabeledValue(stringResource(R.string.label_version), alert.scenarioVersion?.takeIf { it.isNotBlank() })
                LabeledValue(stringResource(R.string.label_kind), alert.kind)
                if (alert.simulated) LabeledValue(stringResource(R.string.label_mode), stringResource(R.string.mode_simulation))
                alert.meta.orEmpty()
                    .filter { !it.key.isNullOrBlank() && !it.value.isNullOrBlank() }
                    .forEach { LabeledValue(it.key!!, it.value) }
            }
        }

        Text(stringResource(R.string.alert_decisions), style = MaterialTheme.typography.titleMedium)
        if (alert.allDecisions.isEmpty()) {
            Text(stringResource(R.string.none), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            alert.allDecisions.forEach { DecisionLine(it) }
        }
        // Space for the floating button.
        Spacer(Modifier.height(96.dp))
    }
}

@Composable
private fun DecisionLine(decision: LapiDecision) {
    val active = decision.isActive()
    val untilText = decision.untilInstant?.let { stringResource(R.string.decision_until, absoluteTime(it)) }
    val expiredText = stringResource(R.string.decision_expired)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(
            decision.type ?: "?",
            if (active) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
            if (active) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            listOfNotNull(
                decision.value,
                if (active) untilText else expiredText,
                decision.origin,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
