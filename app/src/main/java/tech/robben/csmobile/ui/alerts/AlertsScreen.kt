package tech.robben.csmobile.ui.alerts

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import tech.robben.csmobile.R
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.data.LapiAlert
import tech.robben.csmobile.ui.common.CenteredProgress
import tech.robben.csmobile.ui.common.EmptyState
import tech.robben.csmobile.ui.common.ErrorState
import tech.robben.csmobile.ui.common.PagedListViewModel
import tech.robben.csmobile.ui.common.Pill
import tech.robben.csmobile.ui.common.SearchField
import tech.robben.csmobile.ui.common.looksLikeIpOrRange
import tech.robben.csmobile.ui.countryFlag
import tech.robben.csmobile.ui.relativeTime
import tech.robben.csmobile.ui.shortScenario

/** Exact filter from a dashboard entry; unlike the free search, "US" does not match "http-bad-user-agent". */
data class AlertFilter(val kind: Kind, val value: String) {
    enum class Kind { SCENARIO, COUNTRY, AS }

    fun matches(a: LapiAlert): Boolean = when (kind) {
        Kind.SCENARIO -> a.scenario == value
        Kind.COUNTRY -> a.source?.cn.equals(value, ignoreCase = true)
        Kind.AS -> a.source?.asName == value
    }
}

class AlertsViewModel(
    private val backend: CrowdSecBackend,
    val filter: AlertFilter? = null,
) : PagedListViewModel<LapiAlert>() {

    override val pageSize = 50

    /** What the user typed. IPs and ranges are filtered by the LAPI, anything else locally. */
    var query by mutableStateOf("")
    private var serverFilter: String? = null
    var localFilter by mutableStateOf("")
        private set

    init { reload() }

    fun search() {
        val q = query.trim()
        if (looksLikeIpOrRange(q)) {
            localFilter = ""
            if (serverFilter != q) { serverFilter = q; reload() }
        } else {
            localFilter = q
            if (serverFilter != null) { serverFilter = null; reload() }
        }
    }

    val visibleItems: List<LapiAlert>
        get() {
            val base = filter?.let { f -> items.filter(f::matches) } ?: items
            val f = localFilter.lowercase()
            if (f.isEmpty()) return base
            return base.filter { a ->
                listOfNotNull(a.scenario, a.source?.cn, a.source?.asName, a.source?.display, a.machineId)
                    .any { it.lowercase().contains(f) }
            }
        }

    override suspend fun fetch(after: LapiAlert?): List<LapiAlert> =
        backend.alerts(before = after, ipOrRange = serverFilter, limit = pageSize)

    override fun keyOf(item: LapiAlert) = item.id.toString()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(
    backend: CrowdSecBackend,
    filter: AlertFilter? = null,
    onBack: (() -> Unit)? = null,
    onOpen: (LapiAlert) -> Unit,
) {
    val vm: AlertsViewModel = viewModel(key = filter?.let { "alerts:${it.kind}:${it.value}" }) {
        AlertsViewModel(backend, filter)
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                if (filter == null) {
                    Text(stringResource(R.string.alerts_title))
                } else {
                    val shown = when (filter.kind) {
                        AlertFilter.Kind.SCENARIO -> shortScenario(filter.value)
                        AlertFilter.Kind.COUNTRY -> "${countryFlag(filter.value)} ${filter.value}".trim()
                        AlertFilter.Kind.AS -> filter.value
                    }
                    val label = when (filter.kind) {
                        AlertFilter.Kind.SCENARIO -> R.string.alerts_filter_scenario
                        AlertFilter.Kind.COUNTRY -> R.string.alerts_filter_country
                        AlertFilter.Kind.AS -> R.string.alerts_filter_as
                    }
                    Text(stringResource(label, shown), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            navigationIcon = {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            },
        )
        if (filter != null) {
            Text(
                stringResource(R.string.alerts_filter_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        SearchField(
            value = vm.query,
            onValueChange = { vm.query = it },
            onSearch = vm::search,
            placeholder = stringResource(R.string.alerts_search_hint),
        )
        val error = vm.error
        val visible = vm.visibleItems
        when {
            vm.initialLoading -> CenteredProgress()
            error != null && vm.items.isEmpty() -> ErrorState(error) { vm.reload() }
            else -> PullToRefreshBox(
                isRefreshing = vm.refreshing,
                onRefresh = { vm.reload(pullToRefresh = true) },
                modifier = Modifier.fillMaxSize(),
            ) {
                if (visible.isEmpty() && !vm.hasMore) {
                    EmptyState(
                        when {
                            vm.items.isEmpty() -> stringResource(R.string.alerts_empty)
                            vm.localFilter.isNotEmpty() -> stringResource(R.string.alerts_no_match, vm.localFilter)
                            else -> stringResource(R.string.alerts_filter_empty)
                        },
                    )
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(visible, key = vm::keyOf) { alert ->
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
private fun AlertRow(alert: LapiAlert, onClick: () -> Unit) {
    val active = alert.activeDecisions().size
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
                    alert.source?.asName?.takeIf { it.isNotBlank() },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(relativeTime(alert.createdAt), alert.machineId).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (active > 0) {
                Pill(stringResource(R.string.pill_active, active), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
            }
            if (alert.simulated) {
                Pill(stringResource(R.string.pill_sim), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
            }
        }
    }
}
