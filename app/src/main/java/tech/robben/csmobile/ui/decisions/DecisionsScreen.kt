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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import tech.robben.csmobile.R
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

    /** @param onResult null on success, otherwise the error message (may be blank) */
    fun delete(item: ActiveDecision, onResult: (error: String?) -> Unit) {
        viewModelScope.launch {
            try {
                backend.deleteDecision(item.decision.id)
                all = all.filterNot { it.decision.id == item.decision.id }
                onResult(null)
            } catch (e: Exception) {
                onResult(e.message.orEmpty())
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
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(title = {
                Text(
                    if (vm.all.isNotEmpty()) stringResource(R.string.decisions_title_count, vm.all.size)
                    else stringResource(R.string.decisions_title),
                )
            })
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showBan = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.decisions_add))
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            SearchField(
                value = vm.query,
                onValueChange = { vm.query = it },
                onSearch = {},
                placeholder = stringResource(R.string.decisions_search_hint),
            )
            Row(Modifier.padding(horizontal = 16.dp)) {
                FilterChip(
                    selected = vm.manualOnly,
                    onClick = { vm.manualOnly = !vm.manualOnly },
                    label = { Text(stringResource(R.string.decisions_manual_only)) },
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
                        EmptyState(stringResource(if (vm.all.isEmpty()) R.string.decisions_empty else R.string.decisions_no_match))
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
            title = { Text(stringResource(R.string.decisions_remove_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.decisions_remove_text,
                        item.decision.type ?: stringResource(R.string.decision_default),
                        item.decision.value.orEmpty(),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    vm.delete(item) { error ->
                        val message = when {
                            error == null -> context.getString(R.string.decisions_removed, item.decision.value.orEmpty())
                            error.isBlank() -> context.getString(R.string.decisions_remove_failed)
                            else -> error
                        }
                        scope.launch { snackbar.showSnackbar(message) }
                    }
                }) { Text(stringResource(R.string.decisions_remove)) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun DecisionRow(item: ActiveDecision, onDelete: () -> Unit) {
    val d = item.decision
    val expiresText = d.until?.let { stringResource(R.string.decision_expires, relativeTime(it)) }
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
                    Pill(stringResource(R.string.pill_manual), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                }
                if (d.simulated) {
                    Pill(stringResource(R.string.pill_sim), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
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
                    expiresText,
                    item.alert.source?.asName?.takeIf { it.isNotBlank() },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.decisions_remove_cd))
        }
    }
}
