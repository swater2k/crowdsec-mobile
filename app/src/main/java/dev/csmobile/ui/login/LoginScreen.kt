package dev.csmobile.ui.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.csmobile.AppContainer
import dev.csmobile.data.ApiException
import dev.csmobile.data.CrowdSecApi
import dev.csmobile.data.SessionHolder
import kotlinx.coroutines.launch

class LoginViewModel(
    private val api: CrowdSecApi,
    private val session: SessionHolder,
    initialUrl: String,
    initialUsername: String,
) : ViewModel() {

    var serverUrl by mutableStateOf(initialUrl)
    var username by mutableStateOf(initialUsername)
    var password by mutableStateOf("")
    var totpCode by mutableStateOf("")
    var totpRequired by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val cleartextWarning: Boolean
        get() = serverUrl.trim().startsWith("http://", ignoreCase = true)

    fun submit(onLoggedIn: () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val url = normalizeUrl(serverUrl)
                serverUrl = url
                session.setServer(url, username.trim().ifEmpty { null })

                val status = api.authStatus()
                when {
                    !status.authEnabled || status.authenticated -> onLoggedIn()
                    status.setupRequired ->
                        error = "This Web UI has no user yet. Finish the setup in the browser first."
                    status.passwordLoginDisabled ->
                        error = "Password login is disabled on this server (SSO only). " +
                            "SSO sign-in is not supported in the app yet."
                    else -> {
                        api.login(username.trim(), password, totpCode.takeIf { totpRequired })
                        password = ""
                        totpCode = ""
                        onLoggedIn()
                    }
                }
            } catch (e: ApiException) {
                if (e.requiresTotp) {
                    if (totpRequired) error = e.message
                    totpRequired = true
                } else {
                    error = e.message
                }
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        require(trimmed.isNotEmpty()) { "Please enter the Web UI address" }
        return if (trimmed.contains("://")) trimmed else "https://$trimmed"
    }
}

@Composable
fun LoginScreen(
    container: AppContainer,
    initialUrl: String,
    initialUsername: String,
    onLoggedIn: () -> Unit,
) {
    val vm: LoginViewModel = viewModel {
        LoginViewModel(container.api, container.session, initialUrl, initialUsername)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Connect to CrowdSec Web UI", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Use the same address you open in the browser, including a base path if you use one.",
            style = MaterialTheme.typography.bodyMedium,
        )

        OutlinedTextField(
            value = vm.serverUrl,
            onValueChange = { vm.serverUrl = it },
            label = { Text("Server URL") },
            placeholder = { Text("https://crowdsec.example.com") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            supportingText = if (vm.cleartextWarning) {
                { Text("Unencrypted HTTP – only use this inside your LAN or VPN.") }
            } else null,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = vm.username,
            onValueChange = { vm.username = it },
            label = { Text("Username") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = vm.password,
            onValueChange = { vm.password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        if (vm.totpRequired) {
            OutlinedTextField(
                value = vm.totpCode,
                onValueChange = { vm.totpCode = it.filter(Char::isDigit).take(8) },
                label = { Text("Authenticator code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        vm.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        Button(
            onClick = { vm.submit(onLoggedIn) },
            enabled = !vm.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (vm.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(if (vm.totpRequired) "Verify" else "Sign in")
        }
    }
}
