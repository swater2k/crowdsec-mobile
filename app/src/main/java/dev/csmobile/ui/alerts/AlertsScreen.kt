package dev.csmobile.ui.alerts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.csmobile.data.AlertSummary
import dev.csmobile.data.CrowdSecApi
import dev.csmobile.data.Paginated
import dev.csmobile.ui.common.CenteredProgress
import dev.csmobile.ui.common.EmptyState
import dev.csmobile.ui.common.ErrorState
import dev.csmobile.ui.common.PagedListViewModel
import dev.csmobile.ui.common.Pill
import dev.csmobile.ui.common.SearchField
import dev.csmobile.ui.countryFlag
import dev.csmobile.ui.relativeTime
import dev.csmobile.ui.shortScenario

class AlertsViewModel(private val api: CrowdSecApi) : PagedListViewModel<AlertSummary>() {
    init { reload() }
    override suspend fun fetch(page: Int, query: String?): Paginated<AlertSummary> = api.alerts(page, query)
    override fun keyOf(item: AlertSummary) = "${item.instanceId}:${item.id}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(api: CrowdSecApi, onOpen: (AlertSummary) -> Unit) {
    val vm: AlertsViewModel = viewModel { AlertsViewModel(api) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(if (vm.total > 0) "Alerts (${vm.total})" else "Alerts") })
        SearchField(
            value = vm.query,
            onValueChange = { vm.query = it },
            onSearch = { vm.reload() },
            placeholder = "e.g. scenario:ssh AND country=DE",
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
                    EmptyState("No alerts")
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(vm.items, key = vm::keyOf) { alert ->
                            AlertRow(alert, onClick = { onOpen(alert) })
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

@Composable
private fun AlertRow(alert: AlertSummary, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                shortScenario(alert.scenario),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    "${countryFlag(alert.source?.cn)} ${alert.source?.display ?: "?"}".trim(),
                    alert.target,
                ).joinToString(" → "),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(relativeTime(alert.createdAt), alert.instanceName).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (alert.activeDecisions > 0) {
                Pill(
                    "${alert.activeDecisions} active",
                    MaterialTheme.colorScheme.errorContainer,
                    MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            if (alert.simulated) {
                Pill("sim", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
            }
        }
    }
}
