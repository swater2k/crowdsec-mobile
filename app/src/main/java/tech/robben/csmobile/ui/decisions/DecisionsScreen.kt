package tech.robben.csmobile.ui.decisions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tech.robben.csmobile.R
import tech.robben.csmobile.data.ActiveDecision
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.data.IpRange
import tech.robben.csmobile.ui.common.BanDialog
import tech.robben.csmobile.ui.common.CenteredProgress
import tech.robben.csmobile.ui.common.EmptyState
import tech.robben.csmobile.ui.common.ErrorState
import tech.robben.csmobile.ui.common.ExtendDialog
import tech.robben.csmobile.ui.common.Pill
import tech.robben.csmobile.ui.common.SearchField
import tech.robben.csmobile.ui.common.looksLikeIpOrRange
import tech.robben.csmobile.ui.common.rememberProtectedIps
import tech.robben.csmobile.ui.countryFlag
import tech.robben.csmobile.ui.lock.rememberActionGuard
import tech.robben.csmobile.ui.relativeTime
import tech.robben.csmobile.ui.relativeTimeInline
import tech.robben.csmobile.ui.shortScenario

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

    /** @param onResult null if successful, or the error message (can be blank) */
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
fun DecisionsScreen(backend: CrowdSecBackend, onOpenIp: (String) -> Unit) {
    val vm: DecisionsViewModel = viewModel { DecisionsViewModel(backend) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val guard = rememberActionGuard()
    val ownIps = rememberProtectedIps()
    var showBan by remember { mutableStateOf(false) }
    var showBulk by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ActiveDecision?>(null) }
    var pendingExtend by remember { mutableStateOf<ActiveDecision?>(null) }
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (vm.all.isNotEmpty()) stringResource(R.string.decisions_title_count, vm.all.size)
                        else stringResource(R.string.decisions_title),
                    )
                },
                actions = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.decisions_bulk)) },
                            onClick = { menuOpen = false; showBulk = true },
                        )
                    }
                },
            )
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
                                DecisionRow(
                                    item,
                                    ownIps?.matches(item.decision.value) == true,
                                    onOpen = item.decision.value?.takeIf(::looksLikeIpOrRange)?.let { v -> { onOpenIp(v) } },
                                    onExtend = { pendingExtend = item },
                                    onDelete = { pendingDelete = item },
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBulk) {
        BulkUnbanDialog(
            backend = backend,
            decisions = vm.all,
            onDismiss = { showBulk = false },
            onDone = { message ->
                showBulk = false
                vm.reload()
                scope.launch { snackbar.showSnackbar(message) }
            },
        )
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

    pendingExtend?.let { item ->
        ExtendDialog(
            backend = backend,
            item = item,
            onDismiss = { pendingExtend = null },
            onDone = { message ->
                pendingExtend = null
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
                    scope.launch {
                        if (!guard.allow()) return@launch
                        vm.delete(item) { error ->
                            val message = when {
                                error == null -> context.getString(R.string.decisions_removed, item.decision.value.orEmpty())
                                error.isBlank() -> context.getString(R.string.decisions_remove_failed)
                                else -> error
                            }
                            scope.launch { snackbar.showSnackbar(message) }
                        }
                    }
                }) { Text(stringResource(R.string.decisions_remove)) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun DecisionRow(
    item: ActiveDecision,
    isProtected: Boolean,
    onOpen: (() -> Unit)?,
    onExtend: () -> Unit,
    onDelete: () -> Unit,
) {
    val d = item.decision
    val expiresText = d.untilInstant?.let { stringResource(R.string.decision_expires, relativeTimeInline(it)) }
    Row(
        modifier = Modifier.fillMaxWidth()
            .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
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
                if (isProtected) {
                    Pill(stringResource(R.string.pill_own_ip), MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)
                }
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
        IconButton(onClick = onExtend) {
            Icon(Icons.Filled.DateRange, contentDescription = stringResource(R.string.extend_cd))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.decisions_remove_cd))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BulkUnbanDialog(
    backend: CrowdSecBackend,
    decisions: List<ActiveDecision>,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val guard = rememberActionGuard()
    var byScenario by remember { mutableStateOf(false) }
    var ip by remember { mutableStateOf("") }
    var scenario by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scenarios = remember(decisions) { decisions.mapNotNull { it.decision.scenario }.distinct().sorted() }

    val target = ip.trim()
    val valid = if (byScenario) scenario != null else looksLikeIpOrRange(target)
    val listed = if (byScenario) decisions.count { it.decision.scenario == scenario }
    else IpRange.parse(target)?.let { t ->
        decisions.count { IpRange.parse(it.decision.value)?.contains(t) == true }
    } ?: 0

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.bulk_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !byScenario, onClick = { byScenario = false }, label = { Text(stringResource(R.string.bulk_by_ip)) })
                    FilterChip(selected = byScenario, onClick = { byScenario = true }, label = { Text(stringResource(R.string.bulk_by_scenario)) })
                }
                if (!byScenario) {
                    OutlinedTextField(
                        value = ip,
                        onValueChange = { ip = it.trim() },
                        label = { Text(stringResource(R.string.bulk_by_ip)) },
                        placeholder = { Text("203.0.113.7 · 198.51.100.0/24") },
                        singleLine = true,
                        isError = ip.isNotEmpty() && !valid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(stringResource(R.string.bulk_ip_hint), style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(stringResource(R.string.bulk_scenario_hint), style = MaterialTheme.typography.bodySmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    ) {
                        scenarios.forEach { sc ->
                            FilterChip(selected = scenario == sc, onClick = { scenario = sc }, label = { Text(shortScenario(sc)) })
                        }
                    }
                }
                if (valid) {
                    Text(stringResource(R.string.bulk_listed, listed), style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = valid && !busy, onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        if (!guard.allow()) return@launch
                        val n = if (byScenario) backend.deleteDecisions(scenario = scenario)
                        else backend.deleteDecisions(ipOrRange = target)
                        onDone(context.resources.getQuantityString(R.plurals.bulk_done, n, n))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: e.javaClass.simpleName
                    } finally {
                        busy = false
                    }
                }
            }) { Text(stringResource(R.string.bulk_confirm)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
