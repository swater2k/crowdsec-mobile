package tech.robben.csmobile.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.net.Uri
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tech.robben.csmobile.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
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

    /** Poll state of the profile shown in the app. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state = container.profiles.active
        .flatMapLatest { p -> if (p == null) flowOf(null) else container.notifications.stateFlow(p.id) }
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
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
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
            Text(stringResource(R.string.settings_notifications), style = MaterialTheme.typography.titleLarge)

            if (!allowed && (s.pollingNeeded || s.dailySummary)) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.settings_blocked))
                        Button(onClick = ::ensurePermission) { Text(stringResource(R.string.settings_allow)) }
                    }
                }
            }

            SwitchRow(
                title = stringResource(R.string.settings_important),
                description = stringResource(R.string.settings_important_desc),
                checked = s.importantScenarios,
                onChange = { on -> toggle(on) { it.copy(importantScenarios = on) } },
            )
            if (s.importantScenarios) {
                PatternsField(s.importantPatterns) { patterns -> vm.update { it.copy(importantPatterns = patterns) } }
            }
            HorizontalDivider()

            SwitchRow(
                title = stringResource(R.string.settings_new),
                description = stringResource(R.string.settings_new_desc),
                checked = s.newDecisions,
                onChange = { on -> toggle(on) { it.copy(newDecisions = on) } },
            )
            HorizontalDivider()

            SwitchRow(
                title = stringResource(R.string.settings_unreachable),
                description = stringResource(R.string.settings_unreachable_desc, PollWorker.FAILURES_BEFORE_ALERT),
                checked = s.unreachable,
                onChange = { on -> toggle(on) { it.copy(unreachable = on) } },
            )
            HorizontalDivider()

            SwitchRow(
                title = stringResource(R.string.settings_daily),
                description = stringResource(R.string.settings_daily_desc),
                checked = s.dailySummary,
                onChange = { on -> toggle(on) { it.copy(dailySummary = on) } },
            )
            if (s.dailySummary) {
                HourSlider(s.dailyHour) { hour -> vm.update { it.copy(dailyHour = hour) } }
            }
            HorizontalDivider()

            if (s.pollingNeeded) {
                Text(stringResource(R.string.settings_interval), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NotificationSettings.INTERVALS.forEach { minutes ->
                        FilterChip(
                            selected = s.intervalMinutes == minutes,
                            onClick = { vm.update { it.copy(intervalMinutes = minutes) } },
                            label = { Text(stringResource(R.string.settings_minutes, minutes)) },
                        )
                    }
                }
                Text(
                    stringResource(R.string.settings_battery),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    ensurePermission()
                    Notifier.test(context)
                }) { Text(stringResource(R.string.settings_test)) }
                if (s.pollingNeeded) {
                    OutlinedButton(
                        enabled = !vm.checking,
                        onClick = { vm.checkNow { outcome -> scope.launch { snackbar.showSnackbar(outcome) } } },
                    ) { Text(stringResource(if (vm.checking) R.string.settings_checking else R.string.settings_check_now)) }
                }
            }
            pollState?.let { st ->
                val last = if (st.lastSuccessMillis > 0) relativeTime(Instant.ofEpochMilli(st.lastSuccessMillis).toString())
                else stringResource(R.string.settings_never)
                val failures = stringResource(R.string.settings_failures, st.consecutiveFailures)
                Text(
                    buildString {
                        append(stringResource(R.string.settings_last_success, last))
                        if (st.consecutiveFailures > 0) append(" · ").append(failures)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.settings_language_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    )
                }) { Text(stringResource(R.string.settings_language)) }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
            }
            Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME))
            Text(
                stringResource(R.string.settings_license),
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
            label = { Text(stringResource(R.string.settings_watchlist)) },
            supportingText = { Text(stringResource(R.string.settings_watchlist_hint)) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (parsed != patterns) {
            TextButton(onClick = { onSave(parsed) }) { Text(stringResource(R.string.settings_watchlist_save)) }
        }
    }
}

@Composable
private fun HourSlider(hour: Int, onChange: (Int) -> Unit) {
    var value by remember(hour) { mutableFloatStateOf(hour.toFloat()) }
    Column {
        Text(stringResource(R.string.settings_daily_at, value.roundToInt()), style = MaterialTheme.typography.bodyMedium)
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
