package tech.robben.csmobile.ui.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tech.robben.csmobile.AppContainer
import tech.robben.csmobile.R
import tech.robben.csmobile.data.BouncerStats
import tech.robben.csmobile.data.MachineStats
import tech.robben.csmobile.data.MetricsClient
import tech.robben.csmobile.data.MetricsSnapshot
import tech.robben.csmobile.ui.common.CenteredProgress
import tech.robben.csmobile.ui.common.ErrorState
import tech.robben.csmobile.ui.common.Pill

/** Activity of one machine or bouncer between two metric snapshots. */
data class Activity(val delta: Long, val seconds: Long)

class ComponentsViewModel(private val container: AppContainer) : ViewModel() {

    /** null = not loaded yet, "" = not configured */
    var metricsUrl by mutableStateOf<String?>(null)
        private set
    var editing by mutableStateOf(false)
    var current by mutableStateOf<MetricsSnapshot?>(null)
        private set
    /** Older snapshot the activity is measured against. */
    var baseline by mutableStateOf<MetricsSnapshot?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var measuring by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    /** The metrics endpoint is stored per profile. */
    private val profile get() = container.profiles.active.value

    val suggestedUrl: String get() = MetricsClient.suggestUrl(profile?.url)

    init {
        metricsUrl = profile?.metricsUrl.orEmpty()
        if (metricsUrl!!.isNotEmpty()) refresh() else editing = true
    }

    fun save(url: String) {
        val p = profile ?: return
        viewModelScope.launch {
            container.profiles.update(p.copy(metricsUrl = url.trim().ifEmpty { null }))
            metricsUrl = url.trim()
            editing = false
            current = null
            baseline = null
            refresh()
        }
    }

    fun refresh() {
        val url = metricsUrl?.takeIf { it.isNotEmpty() } ?: return
        job?.cancel()
        loading = current == null
        error = null
        job = viewModelScope.launch {
            try {
                val snapshot = container.metrics.fetch(url)
                val previous = current
                // Counters only say something over time: measure against the last view,
                // or take a second sample if there is none (or it is too fresh).
                if (previous != null && snapshot.takenAtMillis - previous.takenAtMillis >= MIN_WINDOW_MS) {
                    baseline = previous
                    current = snapshot
                } else {
                    baseline = snapshot
                    current = snapshot
                    loading = false
                    measuring = true
                    delay(SAMPLE_DELAY_MS)
                    current = container.metrics.fetch(url)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                loading = false
                measuring = false
            }
        }
    }

    fun activity(name: String, requestsOf: (MetricsSnapshot) -> Long?): Activity? {
        val base = baseline ?: return null
        val now = current ?: return null
        if (base === now) return null
        val before = requestsOf(base) ?: 0
        val after = requestsOf(now) ?: return null
        return Activity((after - before).coerceAtLeast(0), (now.takenAtMillis - base.takenAtMillis) / 1000)
    }

    private companion object {
        const val MIN_WINDOW_MS = 20_000L
        const val SAMPLE_DELAY_MS = 20_000L
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComponentsScreen(container: AppContainer, onBack: () -> Unit) {
    val vm: ComponentsViewModel = viewModel { ComponentsViewModel(container) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.manage_components)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (!vm.metricsUrl.isNullOrEmpty() && !vm.editing) {
                        IconButton(onClick = { vm.editing = true }) {
                            Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.components_edit))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val url = vm.metricsUrl
            val error = vm.error
            val snapshot = vm.current
            when {
                url == null -> CenteredProgress()
                vm.editing -> SetupCard(initial = url.ifEmpty { vm.suggestedUrl }, onSave = vm::save)
                vm.loading -> CenteredProgress()
                error != null && snapshot == null -> ErrorState(error) { vm.refresh() }
                snapshot != null -> PullToRefreshBox(
                    isRefreshing = false,
                    onRefresh = vm::refresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    ComponentsList(vm, snapshot)
                }
            }
        }
    }
}

@Composable
private fun SetupCard(initial: String, onSave: (String) -> Unit) {
    var text by remember(initial) { mutableStateOf(initial) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.components_setup_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.components_setup_text), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(stringResource(R.string.components_url)) },
            placeholder = { Text("http://192.168.1.10:6060/metrics") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { onSave(text) }, enabled = text.startsWith("http")) {
            Text(stringResource(R.string.components_save))
        }
    }
}

@Composable
private fun ComponentsList(vm: ComponentsViewModel, snapshot: MetricsSnapshot) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        vm.error?.let { err ->
            item { Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        if (vm.measuring) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.components_measuring), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { SectionTitle(stringResource(R.string.components_machines)) }
        if (snapshot.machines.isEmpty()) item { NoneText() }
        items(snapshot.machines, key = { "m:" + it.name }) { m ->
            ComponentCard(
                name = m.name,
                requests = m.requests,
                detail = stringResource(R.string.components_machine_detail, m.heartbeats, m.alertsPushed),
                activity = vm.activity(m.name) { s -> s.machines.firstOrNull { it.name == m.name }?.requests },
            )
        }
        item { SectionTitle(stringResource(R.string.components_bouncers)) }
        if (snapshot.bouncers.isEmpty()) item { NoneText() }
        items(snapshot.bouncers, key = { "b:" + it.name }) { b ->
            ComponentCard(
                name = b.name,
                requests = b.requests,
                detail = stringResource(R.string.components_bouncer_detail, b.decisionsOk, b.decisionsEmpty),
                activity = vm.activity(b.name) { s -> s.bouncers.firstOrNull { it.name == b.name }?.requests },
            )
        }
        item {
            Text(
                stringResource(R.string.components_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun NoneText() {
    Text(stringResource(R.string.none), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ComponentCard(name: String, requests: Long, detail: String, activity: Activity?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                when {
                    activity == null -> Unit
                    activity.delta > 0 -> Pill(
                        stringResource(R.string.components_active, activity.delta.toInt(), activity.seconds.toInt()),
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    else -> Pill(
                        stringResource(R.string.components_idle, activity.seconds.toInt()),
                        MaterialTheme.colorScheme.errorContainer,
                        MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            Text(stringResource(R.string.components_requests, requests.toInt()), style = MaterialTheme.typography.bodySmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
