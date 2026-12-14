package tech.robben.csmobile.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import tech.robben.csmobile.R
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import tech.robben.csmobile.data.Count
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.data.DashboardStats
import tech.robben.csmobile.data.StatsWindow
import tech.robben.csmobile.ui.common.CenteredProgress
import tech.robben.csmobile.ui.common.ErrorState
import tech.robben.csmobile.ui.common.Load
import tech.robben.csmobile.ui.countryFlag
import tech.robben.csmobile.ui.shortScenario
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class DashboardViewModel(private val backend: CrowdSecBackend) : ViewModel() {
    var window by mutableStateOf(StatsWindow.DAY)
        private set
    var state by mutableStateOf<Load<DashboardStats>>(Load.Loading)
        private set
    var refreshing by mutableStateOf(false)
        private set
    private var job: Job? = null

    init { load() }

    fun select(newWindow: StatsWindow) {
        if (newWindow == window) return
        window = newWindow
        load()
    }

    fun load(pullToRefresh: Boolean = false) {
        job?.cancel()
        if (pullToRefresh) refreshing = true else state = Load.Loading
        job = viewModelScope.launch {
            try {
                state = Load.Ok(backend.dashboard(window))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state = Load.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                refreshing = false
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    backend: CrowdSecBackend,
    serverLabel: String,
    onSignOut: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val vm: DashboardViewModel = viewModel { DashboardViewModel(backend) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Column {
                    Text(stringResource(R.string.dashboard_title))
                    Text(serverLabel, style = MaterialTheme.typography.labelSmall)
                }
            },
            actions = {
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings))
                }
                IconButton(onClick = onSignOut) {
                    Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = stringResource(R.string.sign_out))
                }
            },
        )
        Row(
            Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatsWindow.entries.forEach { w ->
                FilterChip(selected = vm.window == w, onClick = { vm.select(w) }, label = { Text(stringResource(w.labelRes)) })
            }
        }
        when (val s = vm.state) {
            Load.Loading -> CenteredProgress()
            is Load.Failed -> ErrorState(s.message) { vm.load() }
            is Load.Ok -> PullToRefreshBox(
                isRefreshing = vm.refreshing,
                onRefresh = { vm.load(pullToRefresh = true) },
                modifier = Modifier.fillMaxSize(),
            ) {
                DashboardContent(s.value)
            }
        }
    }
}

@Composable
private fun DashboardContent(stats: DashboardStats) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(16.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard(
                    stringResource(R.string.dashboard_alerts, stringResource(stats.window.labelRes)),
                    if (stats.truncated) "${stats.alerts}+" else "${stats.alerts}",
                    null,
                    Modifier.weight(1f),
                )
                StatCard(
                    stringResource(R.string.dashboard_active),
                    "${stats.activeDecisions}",
                    if (stats.manualDecisions > 0) stringResource(R.string.dashboard_manual, stats.manualDecisions) else null,
                    Modifier.weight(1f),
                )
            }
        }
        if (stats.truncated) {
            item {
                Text(
                    stringResource(R.string.dashboard_truncated),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item { TopList(stringResource(R.string.top_scenarios), stats.topScenarios) { shortScenario(it.label) } }
        item { TopList(stringResource(R.string.top_countries), stats.topCountries) { "${countryFlag(it.extra)} ${it.label}".trim() } }
        item { TopList(stringResource(R.string.top_sources), stats.topSources) { it.label } }
        item { TopList(stringResource(R.string.top_networks), stats.topAs) { it.label } }
        item {
            Text(
                stringResource(R.string.dashboard_no_capi),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, hint: String?, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(value, style = MaterialTheme.typography.displaySmall)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun TopList(title: String, items: List<Count>, label: (Count) -> String) {
    if (items.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            items.forEach { item ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        label(item),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${item.count}", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
