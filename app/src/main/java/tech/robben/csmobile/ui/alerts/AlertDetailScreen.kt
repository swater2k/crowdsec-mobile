package tech.robben.csmobile.ui.alerts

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
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.data.LapiAlert
import tech.robben.csmobile.data.LapiDecision
import tech.robben.csmobile.ui.absoluteTime
import tech.robben.csmobile.ui.common.BanDialog
import tech.robben.csmobile.ui.common.CenteredProgress
import tech.robben.csmobile.ui.common.ErrorState
import tech.robben.csmobile.ui.common.LabeledValue
import tech.robben.csmobile.ui.common.Load
import tech.robben.csmobile.ui.common.Pill
import tech.robben.csmobile.ui.countryFlag
import tech.robben.csmobile.ui.relativeTime
import kotlinx.coroutines.launch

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
            } catch (e: Exception) {
                Load.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertDetailScreen(backend: CrowdSecBackend, id: Long, onBack: () -> Unit) {
    val vm: AlertDetailViewModel = viewModel(key = "alert:$id") { AlertDetailViewModel(backend, id) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var banTarget by remember { mutableStateOf<String?>(null) }

    val alert = when (val s = vm.state) {
        is Load.Ok -> s.value
        else -> null
    }
    val src = alert?.source
    val banValue = if (src != null && src.display != "?" && src.scope.isIpOrRangeScope()) src.display else null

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
            if (banValue != null) {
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
private fun AlertDetailContent(alert: LapiAlert, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(alert.scenario ?: "unknown scenario", style = MaterialTheme.typography.titleLarge)
        alert.message?.takeIf { it != alert.scenario }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Source", style = MaterialTheme.typography.titleMedium)
                val src = alert.source
                LabeledValue("Value", src?.display, mono = true)
                LabeledValue("Scope", src?.scope)
                LabeledValue("Country", src?.cn?.takeIf { it.isNotBlank() }?.let { "${countryFlag(it)} $it" })
                LabeledValue(
                    "AS",
                    listOfNotNull(
                        src?.asNumber?.takeIf { it.isNotBlank() }?.let { "AS$it" },
                        src?.asName?.takeIf { it.isNotBlank() },
                    ).joinToString(" ").ifBlank { null },
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Details", style = MaterialTheme.typography.titleMedium)
                LabeledValue("Created", "${absoluteTime(alert.createdAt)} (${relativeTime(alert.createdAt)})")
                LabeledValue("Machine", alert.machineId)
                LabeledValue("Events", alert.eventsCount?.toString())
                LabeledValue("Version", alert.scenarioVersion?.takeIf { it.isNotBlank() })
                LabeledValue("Kind", alert.kind)
                if (alert.simulated) LabeledValue("Mode", "Simulation")
                alert.meta.orEmpty()
                    .filter { !it.key.isNullOrBlank() && !it.value.isNullOrBlank() }
                    .forEach { LabeledValue(it.key!!, it.value) }
            }
        }

        Text("Decisions", style = MaterialTheme.typography.titleMedium)
        if (alert.allDecisions.isEmpty()) {
            Text("None", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            alert.allDecisions.forEach { DecisionLine(it) }
        }
    }
}

@Composable
private fun DecisionLine(decision: LapiDecision) {
    val active = decision.isActive()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(
            decision.type ?: "?",
            if (active) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
            if (active) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            listOfNotNull(
                decision.value,
                if (active) decision.until?.let { "until ${absoluteTime(it)}" } else "expired",
                decision.origin,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
