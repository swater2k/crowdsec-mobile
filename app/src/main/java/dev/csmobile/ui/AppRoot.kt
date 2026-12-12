package dev.csmobile.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.csmobile.AppContainer
import dev.csmobile.data.BackendException
import dev.csmobile.data.LapiBackend
import dev.csmobile.data.SecureStore
import dev.csmobile.ui.login.LoginScreen
import dev.csmobile.ui.main.MainScaffold
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface RootState {
    data object Loading : RootState
    data class NeedsLogin(val url: String, val machineId: String) : RootState
    data class Offline(val message: String) : RootState
    data class Ready(val serverLabel: String) : RootState
}

class RootViewModel(
    private val lapi: LapiBackend,
    private val store: SecureStore,
) : ViewModel() {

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
                ready()
            } catch (e: BackendException) {
                // Rejected credentials need a new login; anything else is a connectivity problem.
                if (e.status == 401 || e.status == 403) needsLogin() else RootState.Offline(e.message ?: "Error")
            } catch (e: Exception) {
                RootState.Offline(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun onConnected() {
        _state.value = ready()
    }

    fun signOut() {
        viewModelScope.launch {
            lapi.signOut()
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
fun AppRoot(container: AppContainer) {
    val vm: RootViewModel = viewModel { RootViewModel(container.lapi, container.store) }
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

        is RootState.Offline -> Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Can't reach the LAPI", style = MaterialTheme.typography.titleLarge)
            Text(s.message, textAlign = TextAlign.Center)
            Button(onClick = vm::check) { Text("Retry") }
            OutlinedButton(onClick = vm::signOut) { Text("Sign out / change server") }
        }

        is RootState.Ready -> MainScaffold(
            backend = container.lapi,
            serverLabel = s.serverLabel,
            onSignOut = vm::signOut,
        )
    }
}
