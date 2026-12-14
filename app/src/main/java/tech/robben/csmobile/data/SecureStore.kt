package tech.robben.csmobile.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.dataStore by preferencesDataStore(name = "settings")

/** Connection to one LAPI as a dedicated machine (`cscli machines add <id> --password …`). */
data class LapiProfile(
    val url: String,
    val machineId: String,
    val password: String,
)

/**
 * URL and machine ID are stored in plain DataStore; the machine password is encrypted
 * with an AES-GCM key that never leaves the Android Keystore.
 */
class SecureStore(private val context: Context) {

    private val urlKey = stringPreferencesKey("lapi_url")
    private val machineKey = stringPreferencesKey("machine_id")
    private val passwordKey = stringPreferencesKey("machine_password_enc")
    private val metricsUrlKey = stringPreferencesKey("metrics_url")

    suspend fun load(): LapiProfile? {
        val prefs = context.dataStore.data.first()
        val url = prefs[urlKey] ?: return null
        val machine = prefs[machineKey] ?: return null
        val password = prefs[passwordKey]?.let(::decrypt) ?: return null
        return LapiProfile(url, machine, password)
    }

    /** URL and machine ID survive sign-out, so the login form can be prefilled. */
    suspend fun lastConnection(): Pair<String, String> {
        val prefs = context.dataStore.data.first()
        return prefs[urlKey].orEmpty() to prefs[machineKey].orEmpty()
    }

    suspend fun save(profile: LapiProfile) {
        context.dataStore.edit { prefs ->
            prefs[urlKey] = profile.url
            prefs[machineKey] = profile.machineId
            prefs[passwordKey] = encrypt(profile.password)
        }
    }

    /** Prometheus endpoint of the LAPI; optional, only for the machines & bouncers view. */
    suspend fun metricsUrl(): String? = context.dataStore.data.first()[metricsUrlKey]

    suspend fun saveMetricsUrl(url: String?) {
        context.dataStore.edit { prefs ->
            if (url.isNullOrBlank()) prefs.remove(metricsUrlKey) else prefs[metricsUrlKey] = url.trim()
        }
    }

    suspend fun forgetPassword() {
        context.dataStore.edit { it.remove(passwordKey) }
    }

    // --- Keystore crypto -------------------------------------------------------------------

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val payload = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String? = runCatching {
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, IV_LENGTH))
        String(cipher.doFinal(bytes, IV_LENGTH, bytes.size - IV_LENGTH), Charsets.UTF_8)
    }.getOrNull()

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "cs_mobile_credentials_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}
