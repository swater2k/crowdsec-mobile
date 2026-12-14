package tech.robben.csmobile.ui.login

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
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import tech.robben.csmobile.R
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import tech.robben.csmobile.data.LapiBackend
import tech.robben.csmobile.data.LapiProfile
import kotlinx.coroutines.launch

class LoginViewModel(
    private val lapi: LapiBackend,
    private val missingUrlMessage: String,
    initialUrl: String,
    initialMachineId: String,
) : ViewModel() {

    var url by mutableStateOf(initialUrl)
    var machineId by mutableStateOf(initialMachineId.ifEmpty { "mobile" })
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
                lapi.connect(LapiProfile(normalized, machineId.trim(), password))
                password = ""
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

@Composable
fun LoginScreen(
    lapi: LapiBackend,
    initialUrl: String,
    initialMachineId: String,
    onConnected: () -> Unit,
) {
    val missingUrl = stringResource(R.string.login_url_missing)
    val vm: LoginViewModel = viewModel { LoginViewModel(lapi, missingUrl, initialUrl, initialMachineId) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.login_title), style = MaterialTheme.typography.headlineSmall)
        Text(
            stringResource(R.string.login_intro),
            style = MaterialTheme.typography.bodyMedium,
        )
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
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )

        vm.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        Button(
            onClick = { vm.connect(onConnected) },
            enabled = !vm.busy && vm.machineId.isNotBlank() && vm.password.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (vm.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(stringResource(R.string.login_connect))
        }
    }
}
