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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.robben.csmobile.AppContainer
import tech.robben.csmobile.R
import tech.robben.csmobile.data.BackendException
import tech.robben.csmobile.data.LapiProfile
import tech.robben.csmobile.ui.login.LoginScreen
import tech.robben.csmobile.ui.main.MainScaffold
import tech.robben.csmobile.ui.profiles.ProfilesScreen
import tech.robben.csmobile.ui.settings.SettingsScreen

/** Target requested by a tapped notification or widget; [profileId] selects the LAPI. */
sealed interface DeepLink {
    val profileId: String?

    data class Alert(val id: Long, override val profileId: String?) : DeepLink
    data class Decisions(override val profileId: String?) : DeepLink
    /** Only switch to this profile (daily summary, connection notifications). */
    data class Profile(override val profileId: String) : DeepLink
}

sealed interface RootState {
    data object Loading : RootState
    /** No profile stored yet: show the first login. */
    data object NoProfiles : RootState
    data class Offline(val profile: LapiProfile, val message: String) : RootState
    data class Ready(val profile: LapiProfile) : RootState
}

class RootViewModel(private val container: AppContainer) : ViewModel() {

    private val manager = container.profiles
    private val _state = MutableStateFlow<RootState>(RootState.Loading)
    val state = _state.asStateFlow()
    private var checkJob: Job? = null

    init {
        viewModelScope.launch {
            manager.ensureLoaded()
            manager.active.collect { profile ->
                val current = _state.value
                when {
                    profile == null -> _state.value = RootState.NoProfiles
                    // Same profile, only renamed or edited: no new login needed.
                    current is RootState.Ready && current.profile.id == profile.id -> _state.value = RootState.Ready(profile)
                    else -> verifyProfile(profile)
                }
            }
        }
    }

    fun retry() {
        manager.active.value?.let(::verifyProfile)
    }

    private fun verifyProfile(profile: LapiProfile) {
        checkJob?.cancel()
        _state.value = RootState.Loading
        checkJob = viewModelScope.launch {
            _state.value = try {
                manager.backendFor(profile).verify()
                container.rescheduleNotifications()
                container.refreshWidgets()
                RootState.Ready(profile)
            } catch (e: BackendException) {
                RootState.Offline(profile, e.message ?: e.javaClass.simpleName)
            } catch (e: Exception) {
                RootState.Offline(profile, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** @return false when the profile no longer exists (e.g. an old notification) */
    suspend fun switchTo(profileId: String): Boolean {
        if (manager.profile(profileId) == null) return false
        if (manager.active.value?.id != profileId) manager.setActive(profileId)
        return true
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

    // A notification of another profile switches to that profile first.
    LaunchedEffect(deepLink) {
        val id = deepLink?.profileId ?: return@LaunchedEffect
        if (!vm.switchTo(id)) onDeepLinkHandled()
    }

    when (val s = state) {
        RootState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }

        RootState.NoProfiles -> LoginScreen(
            profiles = container.profiles,
            firstProfile = true,
            onConnected = {},
            onCancel = null,
        )

        is RootState.Offline -> OfflinePane(container, s, vm)

        is RootState.Ready -> key(s.profile.id) {
            // Only hand over links for this profile; others wait for the switch.
            val link = deepLink?.takeIf { it.profileId == null || it.profileId == s.profile.id }
            MainScaffold(
                container = container,
                profile = s.profile,
                deepLink = link,
                onDeepLinkHandled = onDeepLinkHandled,
            )
        }
    }
}

private enum class OfflineView { Main, Settings, Profiles, Add }

/** The LAPI of the active profile can't be reached; local screens stay usable. */
@Composable
private fun OfflinePane(container: AppContainer, s: RootState.Offline, vm: RootViewModel) {
    var view by rememberSaveable { mutableStateOf(OfflineView.Main) }
    BackHandler(enabled = view != OfflineView.Main) {
        view = if (view == OfflineView.Add) OfflineView.Profiles else OfflineView.Main
    }
    when (view) {
        OfflineView.Settings -> SettingsScreen(container = container, onBack = { view = OfflineView.Main })
        OfflineView.Profiles -> ProfilesScreen(
            container = container,
            onAdd = { view = OfflineView.Add },
            onBack = { view = OfflineView.Main },
        )
        OfflineView.Add -> LoginScreen(
            profiles = container.profiles,
            firstProfile = false,
            onConnected = { view = OfflineView.Main },
            onCancel = { view = OfflineView.Profiles },
        )
        OfflineView.Main -> Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.offline_title), style = MaterialTheme.typography.titleLarge)
            Text(s.profile.name, style = MaterialTheme.typography.titleMedium)
            Text(s.message, textAlign = TextAlign.Center)
            Button(onClick = vm::retry) { Text(stringResource(R.string.retry)) }
            OutlinedButton(onClick = { view = OfflineView.Profiles }) { Text(stringResource(R.string.profiles_manage)) }
            OutlinedButton(onClick = { view = OfflineView.Settings }) { Text(stringResource(R.string.settings)) }
        }
    }
}
