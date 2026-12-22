package tech.robben.csmobile.ui.ip

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.robben.csmobile.AppContainer
import tech.robben.csmobile.R
import tech.robben.csmobile.data.ActiveDecision
import tech.robben.csmobile.data.CrowdSecBackend
import tech.robben.csmobile.data.CtiException
import tech.robben.csmobile.data.CtiInfo
import tech.robben.csmobile.data.CtiRepository
import tech.robben.csmobile.data.CtiResult
import tech.robben.csmobile.data.IpRange
import tech.robben.csmobile.data.LapiAlert
import tech.robben.csmobile.data.LapiSource
import tech.robben.csmobile.data.ctiBlockReason
import tech.robben.csmobile.ui.absoluteTime
import tech.robben.csmobile.ui.common.BanDialog
import tech.robben.csmobile.ui.common.CenteredProgress
import tech.robben.csmobile.ui.common.ErrorState
import tech.robben.csmobile.ui.common.ExtendDialog
import tech.robben.csmobile.ui.common.LabeledValue
import tech.robben.csmobile.ui.common.Load
import tech.robben.csmobile.ui.common.Pill
import tech.robben.csmobile.ui.common.rememberProtectedIps
import tech.robben.csmobile.ui.countryFlag
import tech.robben.csmobile.ui.lock.rememberActionGuard
import tech.robben.csmobile.ui.relativeTime
import tech.robben.csmobile.ui.relativeTimeInline
import tech.robben.csmobile.ui.shortScenario
import java.time.Instant

data class IpProfile(
    val alerts: List<LapiAlert>,
    val truncated: Boolean,
    val active: List<ActiveDecision>,
    val allowlist: String?,
    val allowlistFailed: Boolean,
) {
    val source: LapiSource? = (alerts.mapNotNull { it.source } + active.mapNotNull { it.alert.source })
        .let { all -> all.firstOrNull { !it.cn.isNullOrBlank() } ?: all.firstOrNull() }

    val firstSeen: String? = alerts.minByOrNull { it.createdInstant ?: Instant.MAX }?.createdAt
    val lastSeen: String? = alerts.maxByOrNull { it.createdInstant ?: Instant.MIN }?.createdAt

    val topScenarios: List<Pair<String, Int>> = alerts.mapNotNull { it.scenario }
        .groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }.take(5)
        .map { it.key to it.value }
}

class IpProfileViewModel(
    private val container: AppContainer,
    private val backend: CrowdSecBackend,
    val value: String,
) : ViewModel() {

    val isRange = IpRange.parse(value)?.isSingle == false

    var state by mutableStateOf<Load<IpProfile>>(Load.Loading)
        private set
    var refreshing by mutableStateOf(false)
        private set

    val hasCtiKey = container.cti.hasKey.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    var ctiBlocked by mutableStateOf(ctiBlockReason(value, emptyList()))
        private set
    var cti by mutableStateOf<CtiResult?>(null)
        private set
    var ctiBusy by mutableStateOf(false)
        private set
    var ctiError by mutableStateOf<String?>(null)
        private set

    init {
        load()
        viewModelScope.launch {
            // This also applies if the alarm for protected IPs is off.
            ctiBlocked = ctiBlockReason(value, container.notifications.settings().protectedIps)
            if (ctiBlocked == null) cti = container.cti.cached(value)
        }
    }

    fun load(pull: Boolean = false) {
        if (pull) refreshing = true else state = Load.Loading
        viewModelScope.launch {
            try {
                state = Load.Ok(fetch())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (state !is Load.Ok) state = Load.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                refreshing = false
            }
        }
    }

    private suspend fun fetch(): IpProfile = coroutineScope {
        val alerts = async { backend.alerts(before = null, ipOrRange = value, limit = ALERT_LIMIT) }
        val active = async {
            val target = IpRange.parse(value)
            backend.activeDecisions().filter { d ->
                val r = IpRange.parse(d.decision.value)
                if (target != null && r != null) r.overlaps(target) else d.decision.value == value
            }
        }
        val allowlist = async { runCatching { backend.checkAllowlist(value) } }
        val list = alerts.await()
        val check = allowlist.await()
        IpProfile(
            alerts = list,
            truncated = list.size >= ALERT_LIMIT,
            active = active.await(),
            allowlist = check.getOrNull(),
            allowlistFailed = check.isFailure,
        )
    }

    fun lookupCti() {
        if (ctiBusy || ctiBlocked != null) return
        ctiBusy = true
        ctiError = null
        viewModelScope.launch {
            try {
                // The list can change while the screen is open.
                ctiBlocked = ctiBlockReason(value, container.notifications.settings().protectedIps)
                if (ctiBlocked != null) return@launch
                cti = container.cti.lookup(value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CtiException) {
                val ctx = container.context
                ctiError = when (e.kind) {
                    CtiException.Kind.NO_KEY -> ctx.getString(R.string.cti_err_no_key)
                    CtiException.Kind.INVALID_KEY -> ctx.getString(R.string.cti_err_key)
                    CtiException.Kind.QUOTA -> ctx.getString(R.string.cti_err_quota)
                    CtiException.Kind.NETWORK -> ctx.getString(R.string.cti_err_network, e.message.orEmpty())
                    CtiException.Kind.UNEXPECTED -> ctx.getString(R.string.cti_err_unexpected, e.message.orEmpty())
                }
            } catch (e: Exception) {
                ctiError = container.context.getString(R.string.cti_err_network, e.message ?: e.javaClass.simpleName)
            } finally {
                ctiBusy = false
            }
        }
    }

    suspend fun unbanOne(item: ActiveDecision): String = try {
        backend.deleteDecision(item.decision.id)
        load(pull = true)
        container.context.getString(R.string.decisions_removed, item.decision.value.orEmpty())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message ?: container.context.getString(R.string.decisions_remove_failed)
    }

    suspend fun unbanAll(): String = try {
        val n = if (isRange) deleteListed() else backend.deleteDecisions(ipOrRange = value)
        load(pull = true)
        container.context.resources.getQuantityString(R.plurals.bulk_done, n, n)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message ?: container.context.getString(R.string.decisions_remove_failed)
    }

    /** For a range, the filter of the LAPI does not find the single IPs in the range. */
    private suspend fun deleteListed(): Int {
        val s = state
        val active = if (s is Load.Ok) s.value.active else emptyList()
        active.forEach { backend.deleteDecision(it.decision.id) }
        return active.size
    }

    companion object {
        const val ALERT_LIMIT = 100
    }
}

private sealed interface PendingUnban {
    data class One(val item: ActiveDecision) : PendingUnban
    data object All : PendingUnban
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IpProfileScreen(
    container: AppContainer,
    backend: CrowdSecBackend,
    value: String,
    onBack: () -> Unit,
    onOpenAlert: (Long) -> Unit,
) {
    val vm: IpProfileViewModel = viewModel(key = "ip:$value") { IpProfileViewModel(container, backend, value) }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val guard = rememberActionGuard()
    var menuOpen by remember { mutableStateOf(false) }
    var showBan by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PendingUnban?>(null) }
    var pendingExtend by remember { mutableStateOf<ActiveDecision?>(null) }
    val showWeb = !vm.isRange && vm.ctiBlocked != CtiRepository.Blocked.NOT_PUBLIC

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(value, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(enabled = !vm.refreshing, onClick = { vm.load(pull = true) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.ip_reload))
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.ip_copy)) },
                            onClick = {
                                menuOpen = false
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("IP", value))
                                // Android 13 and newer show their own message.
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    Toast.makeText(context, R.string.ip_copied, Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                        if (showWeb) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.ip_open_cti_web)) },
                                onClick = {
                                    menuOpen = false
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CtiRepository.webUrl(value))))
                                    }
                                },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showBan = true },
                icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                text = { Text(stringResource(R.string.ip_ban)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when (val s = vm.state) {
            Load.Loading -> CenteredProgress()
            is Load.Failed -> ErrorState(s.message) { vm.load() }
            is Load.Ok -> ProfileContent(
                vm = vm,
                profile = s.value,
                onUnbanOne = { pending = PendingUnban.One(it) },
                onExtend = { pendingExtend = it },
                onUnbanAll = { pending = PendingUnban.All },
                onOpenAlert = onOpenAlert,
                modifier = Modifier.padding(padding),
            )
        }
    }

    pending?.let { p ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.decisions_remove_title)) },
            text = {
                Text(
                    when (p) {
                        is PendingUnban.One -> stringResource(
                            R.string.decisions_remove_text,
                            p.item.decision.type ?: stringResource(R.string.decision_default),
                            p.item.decision.value.orEmpty(),
                        )
                        PendingUnban.All -> stringResource(
                            if (vm.isRange) R.string.ip_unban_all_range_confirm else R.string.ip_unban_all_confirm,
                            value,
                        )
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    scope.launch {
                        if (!guard.allow()) return@launch
                        val message = when (p) {
                            is PendingUnban.One -> vm.unbanOne(p.item)
                            PendingUnban.All -> vm.unbanAll()
                        }
                        snackbar.showSnackbar(message)
                    }
                }) { Text(stringResource(R.string.decisions_remove)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    pendingExtend?.let { item ->
        ExtendDialog(
            backend = backend,
            item = item,
            onDismiss = { pendingExtend = null },
            onDone = { message ->
                pendingExtend = null
                vm.load(pull = true)
                scope.launch { snackbar.showSnackbar(message) }
            },
        )
    }

    if (showBan) {
        BanDialog(
            backend = backend,
            initialValue = value,
            onDismiss = { showBan = false },
            onDone = { message ->
                showBan = false
                vm.load(pull = true)
                scope.launch { snackbar.showSnackbar(message) }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileContent(
    vm: IpProfileViewModel,
    profile: IpProfile,
    onUnbanOne: (ActiveDecision) -> Unit,
    onExtend: (ActiveDecision) -> Unit,
    onUnbanAll: () -> Unit,
    onOpenAlert: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ownIps = rememberProtectedIps()
    val hasKey by vm.hasCtiKey.collectAsStateWithLifecycle()
    val src = profile.source

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (profile.active.isNotEmpty()) {
                Pill(
                    stringResource(R.string.ip_status_banned, profile.active.size),
                    MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer,
                )
            } else {
                Pill(
                    stringResource(R.string.ip_status_not_banned),
                    MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                profile.allowlist != null -> Pill(
                    stringResource(R.string.ip_status_allowlisted, profile.allowlist),
                    MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer,
                )
                profile.allowlistFailed -> Pill(
                    stringResource(R.string.ip_status_allowlist_unknown),
                    MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (ownIps?.matches(vm.value) == true) {
                Pill(stringResource(R.string.pill_own_ip), MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.ip_origin), style = MaterialTheme.typography.titleMedium)
                LabeledValue(
                    stringResource(R.string.label_country),
                    src?.cn?.takeIf { it.isNotBlank() }?.let { "${countryFlag(it)} $it" },
                )
                LabeledValue(
                    stringResource(R.string.label_as),
                    listOfNotNull(
                        src?.asNumber?.takeIf { it.isNotBlank() }?.let { "AS$it" },
                        src?.asName?.takeIf { it.isNotBlank() },
                    ).joinToString(" ").ifBlank { null },
                )
                LabeledValue(stringResource(R.string.ip_network), src?.range?.takeIf { it.isNotBlank() }, mono = true)
                LabeledValue(
                    stringResource(R.string.ip_alert_count),
                    if (profile.truncated) "${IpProfileViewModel.ALERT_LIMIT}+" else profile.alerts.size.toString(),
                )
                LabeledValue(stringResource(R.string.ip_last_alert), profile.lastSeen?.let { "${absoluteTime(it)} (${relativeTimeInline(it)})" })
                LabeledValue(stringResource(R.string.ip_first_alert), profile.firstSeen?.let { absoluteTime(it) })
                if (src == null && profile.alerts.isEmpty()) {
                    Text(
                        stringResource(R.string.ip_no_data),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (profile.active.isNotEmpty()) {
            Text(stringResource(R.string.ip_active_title, profile.active.size), style = MaterialTheme.typography.titleMedium)
            profile.active.forEach { item ->
                ActiveLine(item, onExtend = { onExtend(item) }, onDelete = { onUnbanOne(item) })
            }
            OutlinedButton(onClick = onUnbanAll, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ip_unban_all))
            }
        }

        if (hasKey) CtiCard(vm)

        if (profile.topScenarios.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.ip_scenarios), style = MaterialTheme.typography.titleMedium)
                    profile.topScenarios.forEach { (scenario, count) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                shortScenario(scenario),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(count.toString(), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }

        if (profile.alerts.isNotEmpty()) {
            Text(stringResource(R.string.ip_history), style = MaterialTheme.typography.titleMedium)
            Column {
                profile.alerts.forEach { alert ->
                    HistoryRow(alert) { onOpenAlert(alert.id) }
                    HorizontalDivider()
                }
            }
        }
        // Space for the floating button.
        Spacer(Modifier.height(96.dp))
    }
}

@Composable
private fun ActiveLine(item: ActiveDecision, onExtend: () -> Unit, onDelete: () -> Unit) {
    val d = item.decision
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(d.type ?: "ban", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                Text(d.value.orEmpty(), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
            }
            Text(
                listOfNotNull(
                    shortScenario(d.scenario),
                    d.untilInstant?.let { stringResource(R.string.decision_expires, relativeTimeInline(it)) },
                    d.origin,
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onExtend) {
            Icon(Icons.Filled.DateRange, contentDescription = stringResource(R.string.extend_cd))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.decisions_remove_cd))
        }
    }
}

@Composable
private fun HistoryRow(alert: LapiAlert, onClick: () -> Unit) {
    val active = alert.activeDecisions().size
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(shortScenario(alert.scenario), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(relativeTime(alert.createdAt), alert.machineId).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (active > 0) {
            Pill(stringResource(R.string.pill_active, active), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

@Composable
private fun CtiCard(vm: IpProfileViewModel) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.cti_title), style = MaterialTheme.typography.titleMedium)
            val blocked = vm.ctiBlocked
            val result = vm.cti
            when {
                blocked != null -> Text(
                    stringResource(
                        when (blocked) {
                            CtiRepository.Blocked.RANGE -> R.string.cti_blocked_range
                            CtiRepository.Blocked.NOT_PUBLIC -> R.string.cti_blocked_private
                            CtiRepository.Blocked.PROTECTED -> R.string.cti_blocked_own
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                result == null -> {
                    Text(
                        stringResource(R.string.cti_quota_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LookupButton(vm, R.string.cti_lookup, filled = true)
                }
                else -> {
                    val info = result.info
                    if (info == null) {
                        Text(stringResource(R.string.cti_unknown_ip), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        CtiDetails(info)
                    }
                    Text(
                        buildString {
                            append(stringResource(R.string.cti_fetched, relativeTimeInline(Instant.ofEpochMilli(result.fetchedAtMillis))))
                            result.remaining?.let { append(" · ").append(stringResource(R.string.cti_remaining, it)) }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LookupButton(vm, R.string.cti_lookup_again, filled = false)
                }
            }
            vm.ctiError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun LookupButton(vm: IpProfileViewModel, @StringRes label: Int, filled: Boolean) {
    val content: @Composable () -> Unit = {
        if (vm.ctiBusy) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Text(stringResource(label))
        }
    }
    if (filled) {
        Button(enabled = !vm.ctiBusy, onClick = vm::lookupCti) { content() }
    } else {
        TextButton(enabled = !vm.ctiBusy, onClick = vm::lookupCti) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CtiDetails(info: CtiInfo) {
    val reputation = info.reputation?.lowercase()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (reputation != null) {
            val (bg, fg) = when (reputation) {
                "malicious" -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.onError
                "suspicious" -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                "safe", "known" -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
            }
            Pill(stringResource(R.string.cti_reputation, reputation), bg, fg)
        }
        info.confidence?.takeIf { it.isNotBlank() }?.let {
            Pill(stringResource(R.string.cti_confidence, it), MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        }
        info.backgroundNoise?.takeIf { it.isNotBlank() && it != "none" }?.let {
            Pill(stringResource(R.string.cti_noise, it), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        }
    }
    Column {
        LabeledValue(stringResource(R.string.cti_classification), info.classifications?.classifications.orEmpty().joinToString(", ") { it.text }.ifBlank { null })
        LabeledValue(stringResource(R.string.cti_false_positive), info.classifications?.falsePositives.orEmpty().joinToString(", ") { it.text }.ifBlank { null })
        LabeledValue(stringResource(R.string.cti_behaviors), info.behaviors.joinToString(", ") { it.text }.ifBlank { null })
        LabeledValue(stringResource(R.string.cti_attacks), info.attackDetails.take(5).joinToString(", ") { it.text }.ifBlank { null })
        info.scores?.overall?.let { s ->
            LabeledValue(
                stringResource(R.string.cti_scores),
                listOfNotNull(
                    s.threat?.let { stringResource(R.string.cti_score_threat, it) },
                    s.aggressiveness?.let { stringResource(R.string.cti_score_aggr, it) },
                    s.trust?.let { stringResource(R.string.cti_score_trust, it) },
                ).joinToString(" · ").ifBlank { null },
            )
        }
        LabeledValue(
            stringResource(R.string.label_country),
            listOfNotNull(
                info.location?.country?.takeIf { it.isNotBlank() }?.let { "${countryFlag(it)} $it" },
                info.location?.city?.takeIf { it.isNotBlank() },
            ).joinToString(", ").ifBlank { null },
        )
        LabeledValue(
            stringResource(R.string.label_as),
            listOfNotNull(info.asNum?.takeIf { it.isNotBlank() }?.let { "AS$it" }, info.asName).joinToString(" ").ifBlank { null },
        )
        LabeledValue(stringResource(R.string.ip_network), info.ipRange, mono = true)
        LabeledValue(stringResource(R.string.cti_rdns), info.reverseDns, mono = true)
        LabeledValue(stringResource(R.string.cti_first_seen), info.history?.firstSeen?.let { absoluteTime(it) })
        LabeledValue(stringResource(R.string.cti_last_seen), info.history?.lastSeen?.let { "${absoluteTime(it)} (${relativeTimeInline(it)})" })
        LabeledValue(
            stringResource(R.string.cti_targets),
            info.targetCountries.entries.sortedByDescending { it.value }.take(3)
                .joinToString(", ") { "${countryFlag(it.key)} ${it.key} ${it.value} %" }.ifBlank { null },
        )
    }
}
