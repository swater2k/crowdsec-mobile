package tech.robben.csmobile.ui.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tech.robben.csmobile.R
import tech.robben.csmobile.data.BackendException
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.data.LapiAllowlist
import tech.robben.csmobile.data.LapiAllowlistItem
import tech.robben.csmobile.ui.common.CenteredProgress
import tech.robben.csmobile.ui.common.EmptyState
import tech.robben.csmobile.ui.common.ErrorState
import tech.robben.csmobile.ui.common.Load
import tech.robben.csmobile.ui.common.Pill
import tech.robben.csmobile.ui.relativeTime
import tech.robben.csmobile.ui.relativeTimeInline

class AllowlistsViewModel(private val backend: CrowdSecBackend) : ViewModel() {
    var state by mutableStateOf<Load<List<LapiAllowlist>>>(Load.Loading)
        private set
    var refreshing by mutableStateOf(false)
        private set
    /** Set when the LAPI is too old for central allowlists. */
    var unsupported by mutableStateOf(false)
        private set

    init { load() }

    fun load(pullToRefresh: Boolean = false) {
        if (pullToRefresh) refreshing = true else state = Load.Loading
        viewModelScope.launch {
            try {
                state = Load.Ok(backend.allowlists().sortedBy { it.name.lowercase() })
                unsupported = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackendException) {
                if (e.status == 404 || e.status == 405) {
                    unsupported = true
                    state = Load.Ok(emptyList())
                } else {
                    state = Load.Failed(e.message ?: e.javaClass.simpleName)
                }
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
fun AllowlistsScreen(backend: CrowdSecBackend, onBack: () -> Unit) {
    val vm: AllowlistsViewModel = viewModel { AllowlistsViewModel(backend) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.manage_allowlists)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (val s = vm.state) {
                Load.Loading -> CenteredProgress()
                is Load.Failed -> ErrorState(s.message) { vm.load() }
                is Load.Ok -> PullToRefreshBox(
                    isRefreshing = vm.refreshing,
                    onRefresh = { vm.load(pullToRefresh = true) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    when {
                        vm.unsupported -> EmptyState(stringResource(R.string.allowlists_unsupported))
                        s.value.isEmpty() -> EmptyState(stringResource(R.string.allowlists_empty))
                        else -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item {
                                Text(
                                    stringResource(R.string.allowlists_readonly),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            items(s.value, key = { it.name }) { AllowlistCard(it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AllowlistCard(list: LapiAllowlist) {
    val items = list.items.orEmpty()
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(list.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    context.resources.getQuantityString(R.plurals.allowlist_entries, items.size, items.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            list.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            if (list.consoleManaged) {
                Pill(
                    stringResource(R.string.allowlist_console),
                    MaterialTheme.colorScheme.secondaryContainer,
                    MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            if (items.isNotEmpty()) HorizontalDivider()
            items.forEach { ItemRow(it) }
        }
    }
}

@Composable
private fun ItemRow(item: LapiAllowlistItem) {
    val expiry = item.expiration?.takeIf { it.isNotBlank() && !it.startsWith("0001-") }
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(item.value ?: "?", style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
        Text(
            listOfNotNull(
                item.description?.takeIf { it.isNotBlank() },
                if (expiry != null) stringResource(R.string.decision_expires, relativeTimeInline(expiry))
                else stringResource(R.string.allowlist_no_expiry),
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
