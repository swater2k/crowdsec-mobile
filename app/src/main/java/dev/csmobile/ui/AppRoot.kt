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
import dev.csmobile.data.ApiException
import dev.csmobile.data.AppConfig
import dev.csmobile.data.CrowdSecApi
import dev.csmobile.data.SessionHolder
import dev.csmobile.ui.login.LoginScreen
import dev.csmobile.ui.main.MainScaffold
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface RootState {
    data object Loading : RootState
    data class NeedsLogin(val serverUrl: String, val username: String) : RootState
    data class Offline(val message: String) : RootState
    data class Ready(val config: AppConfig, val username: String?) : RootState
}

class RootViewModel(
    private val api: CrowdSecApi,
    private val session: SessionHolder,
) : ViewModel() {

    private val _state = MutableStateFlow<RootState>(RootState.Loading)
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            if (session.restore()) check() else _state.value = needsLogin()
        }
    }

    fun check() {
        _state.value = RootState.Loading
        viewModelScope.launch {
            _state.value = try {
                val status = api.authStatus()
                if (status.authenticated && status.passwordChangeRequired) {
                    RootState.Offline("Your account must change its password first. Please sign in once in the browser.")
                } else if (status.authenticated) {
                    RootState.Ready(api.config(), status.user?.username)
                } else {
                    needsLogin()
                }
            } catch (e: ApiException) {
                if (e.status == 401) needsLogin() else RootState.Offline(e.message ?: "Error")
            } catch (e: Exception) {
                RootState.Offline(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun onLoggedIn() = check()

    fun logout() {
        viewModelScope.launch {
            api.logout()
            _state.value = needsLogin()
        }
    }

    private fun needsLogin() =
        RootState.NeedsLogin(session.baseUrl, session.username.orEmpty())
}

@Composable
fun AppRoot(container: AppContainer) {
    val vm: RootViewModel = viewModel { RootViewModel(container.api, container.session) }
    val state by vm.state.collectAsStateWithLifecycle()

    when (val s = state) {
        RootState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }

        is RootState.NeedsLogin -> LoginScreen(
            container = container,
            initialUrl = s.serverUrl,
            initialUsername = s.username,
            onLoggedIn = vm::onLoggedIn,
        )

        is RootState.Offline -> Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Can't reach the server", style = MaterialTheme.typography.titleLarge)
            Text(s.message, textAlign = TextAlign.Center)
            Button(onClick = vm::check) { Text("Retry") }
            OutlinedButton(onClick = vm::logout) { Text("Sign out / change server") }
        }

        is RootState.Ready -> MainScaffold(
            container = container,
            config = s.config,
            username = s.username,
            onLogout = vm::logout,
        )
    }
}
