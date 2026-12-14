package tech.robben.csmobile.ui.decisions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import tech.robben.csmobile.data.ActiveDecision
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.ui.common.BanDialog
import tech.robben.csmobile.ui.common.CenteredProgress
import tech.robben.csmobile.ui.common.EmptyState
import tech.robben.csmobile.ui.common.ErrorState
import tech.robben.csmobile.ui.common.Pill
import tech.robben.csmobile.ui.common.SearchField
import tech.robben.csmobile.ui.countryFlag
import tech.robben.csmobile.ui.relativeTime
import tech.robben.csmobile.ui.shortScenario
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class DecisionsViewModel(private val backend: CrowdSecBackend) : ViewModel() {

    var all by mutableStateOf<List<ActiveDecision>>(emptyList())
        private set
    var initialLoading by mutableStateOf(true)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var query by mutableStateOf("")
    var manualOnly by mutableStateOf(false)
    private var job: Job? = null

    init { reload() }

    val visible: List<ActiveDecision>
        get() {
            val f = query.trim().lowercase()
            return all.filter { d ->
                (!manualOnly || d.isManual) &&
                    (f.isEmpty() || listOfNotNull(
                        d.decision.value, d.decision.scenario, d.decision.type,
                        d.alert.source?.cn, d.alert.source?.asName,
                    ).any { it.lowercase().contains(f) })
            }
        }

    fun reload(pullToRefresh: Boolean = false) {
        job?.cancel()
        if (pullToRefresh) refreshing = true else initialLoading = true
        error = null
        job = viewModelScope.launch {
            try {
                all = backend.activeDecisions()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                initialLoading = false
                refreshing = false
            }
        }
    }

    fun delete(item: ActiveDecision, onResult: (String) -> Unit) {
        viewModelScope.launch {
            try {
                backend.deleteDecision(item.decision.id)
                all = all.filterNot { it.decision.id == item.decision.id }
                onResult("Decision for ${item.decision.value} removed")
            } catch (e: Exception) {
                onResult(e.message ?: "Delete failed")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DecisionsScreen(backend: CrowdSecBackend) {
    val vm: DecisionsViewModel = viewModel { DecisionsViewModel(backend) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showBan by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ActiveDecision?>(null) }

    Scaffold(
        topBar = { TopAppBar(title = { Text(if (vm.all.isNotEmpty()) "Active decisions (${vm.all.size})" else "Active decisions") }) },
        floatingActionButton = {
            FloatingActionButton(onClick = { showBan = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add decision")
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            SearchField(
                value = vm.query,
                onValueChange = { vm.query = it },
                onSearch = {},
                placeholder = "IP, scenario, country, AS …",
            )
            Row(Modifier.padding(horizontal = 16.dp)) {
                FilterChip(
                    selected = vm.manualOnly,
                    onClick = { vm.manualOnly = !vm.manualOnly },
                    label = { Text("Manual only") },
                )
            }
            val error = vm.error
            val visible = vm.visible
            when {
                vm.initialLoading -> CenteredProgress()
                error != null && vm.all.isEmpty() -> ErrorState(error) { vm.reload() }
                else -> PullToRefreshBox(
                    isRefreshing = vm.refreshing,
                    onRefresh = { vm.reload(pullToRefresh = true) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (visible.isEmpty()) {
                        EmptyState(if (vm.all.isEmpty()) "No active decisions" else "Nothing matches the filter")
                    } else {
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(visible, key = { it.key }) { item ->
                                DecisionRow(item, onDelete = { pendingDelete = item })
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBan) {
        BanDialog(
            backend = backend,
            onDismiss = { showBan = false },
            onDone = { message ->
                showBan = false
                vm.reload()
                scope.launch { snackbar.showSnackbar(message) }
            },
        )
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Remove decision?") },
            text = {
                Text(
                    "The ${item.decision.type ?: "decision"} for ${item.decision.value} is deleted from the LAPI. " +
                        "Your bouncers stop blocking it with their next pull.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    vm.delete(item) { message -> scope.launch { snackbar.showSnackbar(message) } }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DecisionRow(item: ActiveDecision, onDelete: () -> Unit) {
    val d = item.decision
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${countryFlag(item.alert.source?.cn)} ${d.value ?: "?"}".trim(),
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = FontFamily.Monospace,
                )
                Pill(d.type ?: "ban", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                if (item.isManual) {
                    Pill("manual", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                }
                if (d.simulated) {
                    Pill("sim", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                }
            }
            Text(
                shortScenario(d.scenario),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    relativeTime(item.alert.createdAt),
                    d.until?.let { "expires ${relativeTime(it)}" },
                    item.alert.source?.asName?.takeIf { it.isNotBlank() },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = "Remove decision")
        }
    }
}
