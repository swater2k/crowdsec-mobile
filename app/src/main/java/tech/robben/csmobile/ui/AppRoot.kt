package tech.robben.csmobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import tech.robben.csmobile.R
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import tech.robben.csmobile.AppContainer
import tech.robben.csmobile.data.BackendException
import tech.robben.csmobile.data.LapiBackend
import tech.robben.csmobile.data.SecureStore
import tech.robben.csmobile.ui.login.LoginScreen
import tech.robben.csmobile.ui.main.MainScaffold
import tech.robben.csmobile.ui.settings.SettingsScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Target requested by a tapped notification. */
sealed interface DeepLink {
    data class Alert(val id: Long) : DeepLink
    data object Decisions : DeepLink
}

sealed interface RootState {
    data object Loading : RootState
    data class NeedsLogin(val url: String, val machineId: String) : RootState
    data class Offline(val message: String) : RootState
    data class Ready(val serverLabel: String) : RootState
}

class RootViewModel(private val container: AppContainer) : ViewModel() {

    private val lapi: LapiBackend = container.lapi
    private val store: SecureStore = container.store

    private val _state = MutableStateFlow<RootState>(RootState.Loading)
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            if (lapi.restore()) check() else _state.value = needsLogin()
        }
    }

    fun check() {
        _state.value = RootState.Loading
        viewModelScope.launch {
            _state.value = try {
                lapi.verify()
                container.rescheduleNotifications()
                container.refreshWidgets()
                ready()
            } catch (e: BackendException) {
                // Rejected credentials need a new login; anything else is a connectivity problem.
                if (e.status == 401 || e.status == 403) needsLogin() else RootState.Offline(e.message ?: e.javaClass.simpleName)
            } catch (e: Exception) {
                RootState.Offline(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun onConnected() {
        // New login (maybe another server): start counting from now, don't replay old alerts.
        viewModelScope.launch {
            container.notifications.resetState()
            container.rescheduleNotifications()
            container.refreshWidgets()
        }
        _state.value = ready()
    }

    fun signOut() {
        viewModelScope.launch {
            lapi.signOut()
            container.stopNotifications()
            _state.value = needsLogin()
        }
    }

    private fun ready(): RootState.Ready {
        val profile = lapi.currentProfile
        val host = profile?.url?.substringAfter("://")?.substringBefore('/') ?: "LAPI"
        return RootState.Ready("${profile?.machineId ?: "?"} @ $host")
    }

    private suspend fun needsLogin(): RootState.NeedsLogin {
        val (url, machine) = store.lastConnection()
        return RootState.NeedsLogin(url, machine)
    }
}

@Composable
fun AppRoot(
    container: AppContainer,
    deepLink: DeepLink? = null,
    onDeepLinkHandled: () -> Unit = {},
) {
    val vm: RootViewModel = viewModel { RootViewModel(container) }
    val state by vm.state.collectAsStateWithLifecycle()

    when (val s = state) {
        RootState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }

        is RootState.NeedsLogin -> LoginScreen(
            lapi = container.lapi,
            initialUrl = s.url,
            initialMachineId = s.machineId,
            onConnected = vm::onConnected,
        )

        is RootState.Offline -> {
            // Settings are local, so they stay reachable while the LAPI is down
            // (e.g. to run "Check now" or change notifications).
            var showSettings by rememberSaveable { mutableStateOf(false) }
            BackHandler(enabled = showSettings) { showSettings = false }
            if (showSettings) {
                SettingsScreen(container = container, onBack = { showSettings = false })
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.offline_title), style = MaterialTheme.typography.titleLarge)
                    Text(s.message, textAlign = TextAlign.Center)
                    Button(onClick = vm::check) { Text(stringResource(R.string.retry)) }
                    OutlinedButton(onClick = { showSettings = true }) { Text(stringResource(R.string.settings)) }
                    OutlinedButton(onClick = vm::signOut) { Text(stringResource(R.string.offline_change_server)) }
                }
            }
        }

        is RootState.Ready -> MainScaffold(
            container = container,
            serverLabel = s.serverLabel,
            onSignOut = vm::signOut,
            deepLink = deepLink,
            onDeepLinkHandled = onDeepLinkHandled,
        )
    }
}
