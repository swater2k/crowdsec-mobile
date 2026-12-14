package tech.robben.csmobile.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.robben.csmobile.AppContainer
import tech.robben.csmobile.BuildConfig
import tech.robben.csmobile.notify.NotificationScheduler
import tech.robben.csmobile.notify.NotificationSettings
import tech.robben.csmobile.notify.Notifier
import tech.robben.csmobile.notify.PollWorker
import tech.robben.csmobile.ui.relativeTime
import java.time.Instant
import kotlin.math.roundToInt

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    val settings = container.notifications.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun update(transform: (NotificationSettings) -> NotificationSettings) {
        viewModelScope.launch {
            val updated = container.notifications.updateSettings(transform)
            NotificationScheduler.apply(container.context, updated)
        }
    }

    val state = container.notifications.stateFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var checking by mutableStateOf(false)
        private set

    fun checkNow(onResult: (String) -> Unit) {
        if (checking) return
        checking = true
        viewModelScope.launch {
            try {
                onResult(NotificationScheduler.checkNow(container.context))
            } finally {
                checking = false
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(container: AppContainer, onBack: () -> Unit) {
    val vm: SettingsViewModel = viewModel { SettingsViewModel(container) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val pollState by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var allowed by remember { mutableStateOf(Notifier.canNotify(context)) }
    LifecycleResumeEffect(Unit) {
        allowed = Notifier.canNotify(context)
        onPauseOrDispose { }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = Notifier.canNotify(context)
    }

    fun ensurePermission() {
        if (allowed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            )
        }
    }

    /** Turning a notification type on asks for the permission first. */
    fun toggle(enable: Boolean, transform: (NotificationSettings) -> NotificationSettings) {
        if (enable) ensurePermission()
        vm.update(transform)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val s = settings ?: return@Scaffold
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Notifications", style = MaterialTheme.typography.titleLarge)

            if (!allowed && (s.pollingNeeded || s.dailySummary)) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Notifications are blocked for this app.")
                        Button(onClick = ::ensurePermission) { Text("Allow notifications") }
                    }
                }
            }

            SwitchRow(
                title = "Important scenarios",
                description = "Own notification with an Unban button for alerts whose scenario contains one of these words.",
                checked = s.importantScenarios,
                onChange = { on -> toggle(on) { it.copy(importantScenarios = on) } },
            )
            if (s.importantScenarios) {
                PatternsField(s.importantPatterns) { patterns -> vm.update { it.copy(importantPatterns = patterns) } }
            }
            HorizontalDivider()

            SwitchRow(
                title = "New decisions",
                description = "One grouped notification per check with the new bans of your own agents.",
                checked = s.newDecisions,
                onChange = { on -> toggle(on) { it.copy(newDecisions = on) } },
            )
            HorizontalDivider()

            SwitchRow(
                title = "LAPI not reachable",
                description = "Tells you after ${PollWorker.FAILURES_BEFORE_ALERT} failed checks in a row, " +
                    "and again when it works. A LAN/VPN-only LAPI is not checked on mobile data without VPN.",
                checked = s.unreachable,
                onChange = { on -> toggle(on) { it.copy(unreachable = on) } },
            )
            HorizontalDivider()

            SwitchRow(
                title = "Daily summary",
                description = "Alerts, active decisions and top scenarios of the last 24 hours.",
                checked = s.dailySummary,
                onChange = { on -> toggle(on) { it.copy(dailySummary = on) } },
            )
            if (s.dailySummary) {
                HourSlider(s.dailyHour) { hour -> vm.update { it.copy(dailyHour = hour) } }
            }
            HorizontalDivider()

            if (s.pollingNeeded) {
                Text("Check every", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NotificationSettings.INTERVALS.forEach { minutes ->
                        FilterChip(
                            selected = s.intervalMinutes == minutes,
                            onClick = { vm.update { it.copy(intervalMinutes = minutes) } },
                            label = { Text("$minutes min") },
                        )
                    }
                }
                Text(
                    "Android may delay background checks to save battery. Exclude the app from battery " +
                        "optimization if notifications arrive late.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    ensurePermission()
                    Notifier.test(context)
                }) { Text("Test notification") }
                if (s.pollingNeeded) {
                    OutlinedButton(
                        enabled = !vm.checking,
                        onClick = { vm.checkNow { outcome -> scope.launch { snackbar.showSnackbar(outcome) } } },
                    ) { Text(if (vm.checking) "Checking …" else "Check now") }
                }
            }
            pollState?.let { st ->
                Text(
                    buildString {
                        append("Last successful check: ")
                        append(if (st.lastSuccessMillis > 0) relativeTime(Instant.ofEpochMilli(st.lastSuccessMillis).toString()) else "never")
                        if (st.consecutiveFailures > 0) append(" · failed checks in a row: ${st.consecutiveFailures}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("About", style = MaterialTheme.typography.titleLarge)
            Text("LAPI Mobile for CrowdSec ${BuildConfig.VERSION_NAME}")
            Text(
                "Free software under the GNU General Public License v3.0. " +
                    "Not affiliated with CrowdSec.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PatternsField(patterns: List<String>, onSave: (List<String>) -> Unit) {
    val stored = patterns.joinToString(", ")
    var text by remember(stored) { mutableStateOf(stored) }
    val parsed = text.split(',').map(String::trim).filter(String::isNotEmpty)
    Column {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Watch list (comma separated)") },
            supportingText = { Text("Matched against the scenario name, e.g. appsec, authelia, ssh-bf") },
            modifier = Modifier.fillMaxWidth(),
        )
        if (parsed != patterns) {
            TextButton(onClick = { onSave(parsed) }) { Text("Save watch list") }
        }
    }
}

@Composable
private fun HourSlider(hour: Int, onChange: (Int) -> Unit) {
    var value by remember(hour) { mutableFloatStateOf(hour.toFloat()) }
    Column {
        Text("Daily at ${value.roundToInt()}:00", style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = value,
            onValueChange = { value = it },
            onValueChangeFinished = { onChange(value.roundToInt()) },
            valueRange = 0f..23f,
            steps = 22,
        )
    }
    LaunchedEffect(hour) { value = hour.toFloat() }
}
