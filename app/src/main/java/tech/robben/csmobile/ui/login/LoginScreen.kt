package tech.robben.csmobile.ui.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import tech.robben.csmobile.R
import tech.robben.csmobile.data.LapiProfile
import tech.robben.csmobile.data.ProfileManager

class LoginViewModel(
    private val profiles: ProfileManager,
    private val missingUrlMessage: String,
) : ViewModel() {

    var name by mutableStateOf("")
    var url by mutableStateOf("")
    var machineId by mutableStateOf("mobile")
    var password by mutableStateOf("")
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val cleartextWarning: Boolean
        get() = url.trim().startsWith("http://", ignoreCase = true)

    fun connect(onConnected: () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val normalized = normalizeUrl(url)
                url = normalized
                profiles.add(
                    LapiProfile(
                        id = LapiProfile.newId(),
                        name = name.trim().ifEmpty { LapiProfile.defaultName(normalized) },
                        url = normalized,
                        machineId = machineId.trim(),
                        password = password,
                    )
                )
                password = ""
                onConnected()
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    /** Adds the demo profile with made-up data – for trying the app and for screenshots. */
    fun demo(name: String, onConnected: () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                profiles.addDemo(name)
                onConnected()
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    private fun normalizeUrl(raw: String): String {
        var value = raw.trim().trimEnd('/')
        require(value.isNotEmpty()) { missingUrlMessage }
        if (!value.contains("://")) value = "https://$value"
        // People often paste the full API path – the app adds /v1 itself.
        return value.removeSuffix("/v1")
    }
}

/**
 * Adds a LAPI profile. [firstProfile] shows the welcome texts; [onCancel] null hides the
 * cancel button (nothing to go back to).
 */
@Composable
fun LoginScreen(
    profiles: ProfileManager,
    firstProfile: Boolean,
    onConnected: () -> Unit,
    onCancel: (() -> Unit)?,
) {
    val missingUrl = stringResource(R.string.login_url_missing)
    val vm: LoginViewModel = viewModel(key = "login:$firstProfile") { LoginViewModel(profiles, missingUrl) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(if (firstProfile) R.string.login_title else R.string.login_title_add),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(stringResource(R.string.login_intro), style = MaterialTheme.typography.bodyMedium)
        Card(Modifier.fillMaxWidth()) {
            Text(
                "cscli machines add ${vm.machineId.ifBlank { "mobile" }} --password '<password>' -f /dev/null",
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp),
            )
        }
        Text(
            stringResource(R.string.login_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = vm.url,
            onValueChange = { vm.url = it },
            label = { Text(stringResource(R.string.login_url)) },
            placeholder = { Text("http://192.168.1.10:8080") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            supportingText = if (vm.cleartextWarning) {
                { Text(stringResource(R.string.login_http_warning)) }
            } else null,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = vm.machineId,
            onValueChange = { vm.machineId = it },
            label = { Text(stringResource(R.string.login_machine_id)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = vm.password,
            onValueChange = { vm.password = it },
            label = { Text(stringResource(R.string.login_password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = vm.name,
            onValueChange = { vm.name = it },
            label = { Text(stringResource(R.string.profiles_name)) },
            supportingText = { Text(stringResource(R.string.login_name_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )

        vm.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            if (onCancel != null) {
                OutlinedButton(onClick = onCancel, enabled = !vm.busy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cancel))
                }
            }
            Button(
                onClick = { vm.connect(onConnected) },
                enabled = !vm.busy && vm.machineId.isNotBlank() && vm.password.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) {
                if (vm.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.login_connect))
            }
        }

        val demoName = stringResource(R.string.demo_profile_name)
        TextButton(
            onClick = { vm.demo(demoName, onConnected) },
            enabled = !vm.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.login_demo)) }
        Text(
            stringResource(R.string.login_demo_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
