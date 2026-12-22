package tech.robben.csmobile.ui.settings

import androidx.annotation.StringRes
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
import tech.robben.csmobile.ui.relativeTimeInline
import tech.robben.csmobile.data.IpRange
import tech.robben.csmobile.data.LockSettings
import tech.robben.csmobile.data.ProtectedIps
import tech.robben.csmobile.ui.lock.AppLock
import tech.robben.csmobile.ui.lock.findActivity
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.net.URL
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

    val lock = container.store.lockSettings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun saveLock(settings: LockSettings) {
        viewModelScope.launch {
            container.store.saveLock(settings)
            // The Unban button in notifications depends on the lock.
            NotificationScheduler.apply(container.context, container.notifications.settings())
        }
    }

    val hasCtiKey = container.cti.hasKey.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun saveCtiKey(key: String?) {
        viewModelScope.launch {
            container.store.saveCtiKey(key)
            if (key.isNullOrBlank()) container.cti.clearCache()
        }
    }

    /** Asks ipify.org for this device's public IPv4 (only on the user's tap). */
    suspend fun publicIp(): String? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL("https://api.ipify.org").openConnection() as HttpURLConnection
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.inputStream.bufferedReader().use { it.readText().trim() }
                .takeIf { IpRange.parse(it) != null }
        }.getOrNull()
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
                title = stringResource(R.string.settings_protect),
                description = stringResource(R.string.settings_protect_desc),
                checked = s.protectOwnIps,
                onChange = { on -> toggle(on) { it.copy(protectOwnIps = on) } },
            )
            if (s.protectOwnIps) {
                ProtectedIpsField(
                    entries = s.protectedIps,
                    fetchPublicIp = vm::publicIp,
                    onSave = { list -> vm.update { it.copy(protectedIps = list) } },
                )
            }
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

            SwitchRow(
                title = stringResource(R.string.settings_quiet),
                description = stringResource(R.string.settings_quiet_desc),
                checked = s.quietHours,
                onChange = { on -> vm.update { it.copy(quietHours = on) } },
            )
            if (s.quietHours) {
                HourSlider(s.quietStart, R.string.settings_quiet_from) { hour -> vm.update { it.copy(quietStart = hour) } }
                HourSlider(s.quietEnd, R.string.settings_quiet_until) { hour -> vm.update { it.copy(quietEnd = hour) } }
                if (s.quietStart == s.quietEnd) {
                    Text(
                        stringResource(R.string.settings_quiet_same),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                SwitchRow(
                    title = stringResource(R.string.settings_quiet_important),
                    description = stringResource(R.string.settings_quiet_important_desc),
                    checked = s.quietKeepImportant,
                    onChange = { on -> vm.update { it.copy(quietKeepImportant = on) } },
                )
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
                val last = if (st.lastSuccessMillis > 0) relativeTimeInline(Instant.ofEpochMilli(st.lastSuccessMillis).toString())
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
            val hasCtiKey by vm.hasCtiKey.collectAsStateWithLifecycle()
            CtiSection(
                hasKey = hasCtiKey,
                onSave = { key ->
                    vm.saveCtiKey(key)
                    scope.launch { snackbar.showSnackbar(context.getString(R.string.cti_key_saved)) }
                },
                onRemove = { vm.saveCtiKey(null) },
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val lockState = vm.lock.collectAsStateWithLifecycle().value
            if (lockState != null) {
                LockSection(
                    lock = lockState,
                    onChange = { updated ->
                        scope.launch {
                            val activity = context.findActivity() as? FragmentActivity ?: return@launch
                            if (!AppLock.isAvailable(context)) {
                                snackbar.showSnackbar(context.getString(R.string.lock_unavailable))
                                return@launch
                            }
                            // Changing the lock always needs authentication (also to prove it works).
                            if (AppLock.authenticate(activity, context.getString(R.string.lock_confirm_title))) {
                                vm.saveLock(updated)
                            }
                        }
                    },
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
            }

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
private fun CtiSection(hasKey: Boolean, onSave: (String) -> Unit, onRemove: () -> Unit) {
    val context = LocalContext.current
    var key by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.cti_section), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(R.string.cti_section_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (hasKey) {
            Text(stringResource(R.string.cti_key_stored), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onRemove, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cti_key_remove))
            }
        } else {
            OutlinedTextField(
                value = key,
                onValueChange = { key = it.trim() },
                label = { Text(stringResource(R.string.cti_key)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                enabled = key.isNotBlank(),
                onClick = { onSave(key); key = "" },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.cti_key_save)) }
            TextButton(onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://app.crowdsec.net/")))
                }
            }) { Text(stringResource(R.string.cti_key_get)) }
        }
    }
}

@Composable
private fun LockSection(lock: LockSettings, onChange: (LockSettings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.lock_section), style = MaterialTheme.typography.titleLarge)
        SwitchRow(
            title = stringResource(R.string.lock_on_open),
            description = stringResource(R.string.lock_on_open_desc),
            checked = lock.onOpen,
            onChange = { onChange(lock.copy(onOpen = it)) },
        )
        SwitchRow(
            title = stringResource(R.string.lock_before_changes),
            description = stringResource(R.string.lock_before_changes_desc),
            checked = lock.beforeChanges,
            onChange = { onChange(lock.copy(beforeChanges = it)) },
        )
        if (lock.any) {
            Text(
                stringResource(R.string.lock_no_unban_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProtectedIpsField(
    entries: List<String>,
    fetchPublicIp: suspend () -> String?,
    onSave: (List<String>) -> Unit,
) {
    val stored = entries.joinToString("\n")
    var text by remember(stored) { mutableStateOf(stored) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.settings_protect_ip_failed)

    val parsed = ProtectedIps.split(text)
    val invalid = parsed.filter { IpRange.parse(it) == null }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(stringResource(R.string.settings_protect_list)) },
            placeholder = { Text("203.0.113.7\n198.51.100.0/24") },
            supportingText = {
                Text(
                    if (invalid.isNotEmpty()) stringResource(R.string.settings_protect_invalid, invalid.joinToString(", "))
                    else stringResource(R.string.settings_protect_list_hint)
                )
            },
            isError = invalid.isNotEmpty(),
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        // Stacked, not side by side: the German labels are too long for one row.
        OutlinedButton(
            enabled = !busy,
            onClick = {
                busy = true
                error = null
                scope.launch {
                    val ip = fetchPublicIp()
                    if (ip == null) error = failed
                    else if (ip !in parsed) text = (parsed + ip).joinToString("\n")
                    busy = false
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.settings_protect_add_public)) }
        if (parsed != entries && invalid.isEmpty()) {
            Button(onClick = { onSave(parsed) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_watchlist_save))
            }
        }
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
private fun HourSlider(hour: Int, @StringRes label: Int = R.string.settings_daily_at, onChange: (Int) -> Unit) {
    var value by remember(hour) { mutableFloatStateOf(hour.toFloat()) }
    Column {
        Text(stringResource(label, value.roundToInt()), style = MaterialTheme.typography.bodyMedium)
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
