package dev.csmobile.ui.decisions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.csmobile.data.CrowdSecApi
import dev.csmobile.data.DecisionItem
import dev.csmobile.data.Paginated
import dev.csmobile.ui.common.BanDialog
import dev.csmobile.ui.common.CenteredProgress
import dev.csmobile.ui.common.EmptyState
import dev.csmobile.ui.common.ErrorState
import dev.csmobile.ui.common.PagedListViewModel
import dev.csmobile.ui.common.Pill
import dev.csmobile.ui.common.SearchField
import dev.csmobile.ui.countryFlag
import dev.csmobile.ui.relativeTime
import dev.csmobile.ui.shortScenario
import kotlinx.coroutines.launch

class DecisionsViewModel(private val api: CrowdSecApi) : PagedListViewModel<DecisionItem>() {
    init { reload() }

    override suspend fun fetch(page: Int, query: String?): Paginated<DecisionItem> = api.decisions(page, query)
    override fun keyOf(item: DecisionItem) = "${item.instanceId}:${item.id}"

    fun delete(item: DecisionItem, onResult: (String) -> Unit) {
        viewModelScope.launch {
            try {
                api.deleteDecision(item.instanceId, item.id)
                removeWhere { keyOf(it) == keyOf(item) }
                onResult("Decision for ${item.value} removed")
            } catch (e: Exception) {
                onResult(e.message ?: "Delete failed")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DecisionsScreen(api: CrowdSecApi, canManage: Boolean) {
    val vm: DecisionsViewModel = viewModel { DecisionsViewModel(api) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showBan by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<DecisionItem?>(null) }

    Scaffold(
        topBar = { TopAppBar(title = { Text(if (vm.total > 0) "Active decisions (${vm.total})" else "Active decisions") }) },
        floatingActionButton = {
            if (canManage) {
                FloatingActionButton(onClick = { showBan = true }) {
                    Icon(Icons.Filled.Add, contentDescription = "Add decision")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            SearchField(
                value = vm.query,
                onValueChange = { vm.query = it },
                onSearch = { vm.reload() },
                placeholder = "e.g. ip:203.0.113 OR country=CN",
            )
            val error = vm.error
            when {
                vm.initialLoading -> CenteredProgress()
                error != null && vm.items.isEmpty() -> ErrorState(error) { vm.reload() }
                else -> PullToRefreshBox(
                    isRefreshing = vm.refreshing,
                    onRefresh = { vm.reload(pullToRefresh = true) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (vm.items.isEmpty()) {
                        EmptyState("No active decisions")
                    } else {
                        LazyColumn(Modifier.fillMaxSize()) {
                            items(vm.items, key = vm::keyOf) { item ->
                                DecisionRow(item, canManage, onDelete = { pendingDelete = item })
                                HorizontalDivider()
                            }
                            if (vm.hasMore) {
                                item {
                                    LaunchedEffect(vm.items.size) { vm.loadMore() }
                                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBan) {
        BanDialog(
            api = api,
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
                    "${item.detail.type ?: item.detail.action ?: "Decision"} for ${item.value}" +
                        (item.instanceName?.let { " on $it" } ?: "") +
                        " will be deleted from CrowdSec. The IP is no longer blocked by your bouncers.",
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
private fun DecisionRow(item: DecisionItem, canManage: Boolean, onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${countryFlag(item.detail.country)} ${item.value ?: "?"}".trim(),
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = FontFamily.Monospace,
                )
                Pill(
                    item.detail.type ?: item.detail.action ?: "ban",
                    MaterialTheme.colorScheme.errorContainer,
                    MaterialTheme.colorScheme.onErrorContainer,
                )
                if (item.simulated) {
                    Pill("sim", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                }
            }
            Text(
                shortScenario(item.scenario),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    relativeTime(item.createdAt),
                    item.detail.expiration?.let { "expires ${relativeTime(it)}" },
                    item.detail.origin,
                    item.instanceName,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (canManage) {
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "Remove decision")
            }
        }
    }
}
