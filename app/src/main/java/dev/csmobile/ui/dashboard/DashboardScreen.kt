package dev.csmobile.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.csmobile.data.CrowdSecApi
import dev.csmobile.data.DashboardStats
import dev.csmobile.data.StatItem
import dev.csmobile.ui.common.CenteredProgress
import dev.csmobile.ui.common.ErrorState
import dev.csmobile.ui.common.Load
import dev.csmobile.ui.countryFlag
import dev.csmobile.ui.shortScenario
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class DashboardViewModel(private val api: CrowdSecApi) : ViewModel() {
    var state by mutableStateOf<Load<DashboardStats>>(Load.Loading)
        private set
    var refreshing by mutableStateOf(false)
        private set

    init { load() }

    fun load(pullToRefresh: Boolean = false) {
        if (pullToRefresh) refreshing = true else state = Load.Loading
        viewModelScope.launch {
            try {
                var stats = api.dashboard()
                // The server answers "pending" while it builds the first aggregate.
                var attempts = 0
                while (stats.pending && attempts++ < 5) {
                    delay(1_500)
                    stats = api.dashboard()
                }
                state = Load.Ok(stats)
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
fun DashboardScreen(api: CrowdSecApi, username: String?, onLogout: () -> Unit) {
    val vm: DashboardViewModel = viewModel { DashboardViewModel(api) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Dashboard") },
            actions = {
                IconButton(onClick = onLogout) {
                    Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Sign out ${username.orEmpty()}")
                }
            },
        )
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
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("Alerts", stats.totals.alerts, Modifier.weight(1f))
                StatCard("Decisions", stats.totals.decisions, Modifier.weight(1f))
            }
        }
        if (stats.stale) {
            item {
                Text(
                    "Data may be outdated – the server is still refreshing its cache.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item { TopList("Top scenarios", stats.topScenarios) { shortScenario(it.label) } }
        item { TopList("Top countries", stats.topCountries) { "${countryFlag(it.countryCode)} ${it.label}".trim() } }
        item { TopList("Top IPs", stats.topIPs) { it.label } }
        item { TopList("Top targets", stats.topTargets) { it.label } }
    }
}

@Composable
private fun StatCard(label: String, value: Int, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text("$value", style = MaterialTheme.typography.displaySmall)
        }
    }
}

@Composable
private fun TopList(title: String, items: List<StatItem>, label: (StatItem) -> String) {
    if (items.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            items.take(5).forEach { item ->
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
