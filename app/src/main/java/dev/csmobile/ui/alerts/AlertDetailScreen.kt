package dev.csmobile.ui.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.csmobile.data.AlertDetail
import dev.csmobile.data.CrowdSecApi
import dev.csmobile.data.Decision
import dev.csmobile.ui.absoluteTime
import dev.csmobile.ui.common.BanDialog
import dev.csmobile.ui.common.CenteredProgress
import dev.csmobile.ui.common.ErrorState
import dev.csmobile.ui.common.LabeledValue
import dev.csmobile.ui.common.Load
import dev.csmobile.ui.common.Pill
import dev.csmobile.ui.countryFlag
import dev.csmobile.ui.relativeTime
import kotlinx.coroutines.launch

class AlertDetailViewModel(
    private val api: CrowdSecApi,
    private val id: String,
    private val instanceId: String?,
) : ViewModel() {
    var state by mutableStateOf<Load<AlertDetail>>(Load.Loading)
        private set

    init { load() }

    fun load() {
        state = Load.Loading
        viewModelScope.launch {
            state = try {
                Load.Ok(api.alert(instanceId, id))
            } catch (e: Exception) {
                Load.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertDetailScreen(
    api: CrowdSecApi,
    id: String,
    instanceId: String?,
    canManage: Boolean,
    onBack: () -> Unit,
) {
    val vm: AlertDetailViewModel = viewModel(key = "alert:$instanceId:$id") {
        AlertDetailViewModel(api, id, instanceId)
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var banTarget by remember { mutableStateOf<String?>(null) }

    val alert = when (val s = vm.state) {
        is Load.Ok -> s.value
        else -> null
    }
    val banValue = alert?.source?.let { it.ip ?: it.range ?: it.value }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Alert #$id") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        floatingActionButton = {
            if (canManage && banValue != null) {
                ExtendedFloatingActionButton(
                    onClick = { banTarget = banValue },
                    icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    text = { Text("Ban source") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when (val s = vm.state) {
            Load.Loading -> CenteredProgress()
            is Load.Failed -> ErrorState(s.message) { vm.load() }
            is Load.Ok -> AlertDetailContent(s.value, Modifier.padding(padding))
        }
    }

    banTarget?.let { target ->
        BanDialog(
            api = api,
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

@Composable
private fun AlertDetailContent(alert: AlertDetail, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(alert.scenario ?: "unknown scenario", style = MaterialTheme.typography.titleLarge)
        alert.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Source", style = MaterialTheme.typography.titleMedium)
                val src = alert.source
                LabeledValue("Value", src?.display, mono = true)
                LabeledValue("Scope", src?.scope)
                LabeledValue("Country", src?.cn?.let { "${countryFlag(it)} $it" })
                LabeledValue("City", src?.city)
                LabeledValue("AS", listOfNotNull(src?.asNumber?.let { "AS$it" }, src?.asName).joinToString(" ").ifBlank { null })
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Details", style = MaterialTheme.typography.titleMedium)
                LabeledValue("Created", "${absoluteTime(alert.createdAt)} (${relativeTime(alert.createdAt)})")
                LabeledValue("Instance", alert.instanceName)
                LabeledValue("Machine", alert.machineAlias ?: alert.machineId)
                LabeledValue("Kind", alert.kind)
                LabeledValue("Events", alert.eventsCount?.toString())
                LabeledValue("Targets", alert.targets.ifEmpty { listOfNotNull(alert.target) }.joinToString("\n").ifBlank { null })
                if (alert.simulated) LabeledValue("Mode", "Simulation")
            }
        }

        Text("Decisions", style = MaterialTheme.typography.titleMedium)
        if (alert.decisions.isEmpty()) {
            Text("None", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            alert.decisions.forEach { DecisionLine(it) }
        }
    }
}

@Composable
private fun DecisionLine(decision: Decision) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Pill(
            decision.type ?: "?",
            if (decision.expired) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.errorContainer,
            if (decision.expired) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onErrorContainer,
        )
        Text(
            listOfNotNull(
                decision.value,
                if (decision.expired) "expired" else decision.stopAt?.let { "until ${absoluteTime(it)}" },
                decision.origin,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
