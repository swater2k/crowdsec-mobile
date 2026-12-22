package tech.robben.csmobile.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.dataStore by preferencesDataStore(name = "settings")

/** One LAPI and the machine that the app uses for the login. */
data class LapiProfile(
    val id: String,
    val name: String,
    val url: String,
    val machineId: String,
    val password: String,
    val metricsUrl: String? = null,
) {
    val host: String get() = url.substringAfter("://").substringBefore('/')

    val isDemo: Boolean get() = url.startsWith(DEMO_URL)

    companion object {
        const val DEMO_URL = "demo://lapi"
        const val DEMO_METRICS_URL = "demo://metrics"

        fun newId(): String = UUID.randomUUID().toString()

        fun defaultName(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore(':')
    }
}

data class LockSettings(
    val onOpen: Boolean = false,
    val beforeChanges: Boolean = false,
) {
    val any: Boolean get() = onOpen || beforeChanges
}

@Serializable
private data class StoredProfile(
    val id: String,
    val name: String,
    val url: String,
    val machineId: String,
    val passwordEnc: String,
    val metricsUrl: String? = null,
)

/** Keeps the profiles. An AES-GCM key in the Android Keystore encrypts the passwords. */
class SecureStore(private val context: Context) {

    private val profilesKey = stringPreferencesKey("profiles_v2")
    private val activeKey = stringPreferencesKey("active_profile")
    private val lockOnOpenKey = booleanPreferencesKey("lock_on_open")
    private val lockChangesKey = booleanPreferencesKey("lock_before_changes")
    private val ctiKeyKey = stringPreferencesKey("cti_key_enc")

    // Versions before 0.6 had only one profile.
    private val legacyUrlKey = stringPreferencesKey("lapi_url")
    private val legacyMachineKey = stringPreferencesKey("machine_id")
    private val legacyPasswordKey = stringPreferencesKey("machine_password_enc")
    private val legacyMetricsKey = stringPreferencesKey("metrics_url")

    private val json = Json { ignoreUnknownKeys = true }
    private val listSerializer = ListSerializer(StoredProfile.serializer())

    val lockSettings: Flow<LockSettings> = context.dataStore.data.map { prefs ->
        LockSettings(onOpen = prefs[lockOnOpenKey] ?: false, beforeChanges = prefs[lockChangesKey] ?: false)
    }

    suspend fun lock(): LockSettings = lockSettings.first()

    val hasCtiKey: Flow<Boolean> = context.dataStore.data.map { !it[ctiKeyKey].isNullOrBlank() }

    suspend fun ctiKey(): String? = context.dataStore.data.first()[ctiKeyKey]?.let(::decrypt)

    suspend fun saveCtiKey(key: String?) {
        val value = key?.trim().orEmpty()
        context.dataStore.edit {
            if (value.isEmpty()) it.remove(ctiKeyKey) else it[ctiKeyKey] = encrypt(value)
        }
    }

    suspend fun saveLock(settings: LockSettings) {
        context.dataStore.edit {
            it[lockOnOpenKey] = settings.onOpen
            it[lockChangesKey] = settings.beforeChanges
        }
    }

    suspend fun profiles(): List<LapiProfile> {
        migrateLegacy()
        return stored().mapNotNull { s ->
            val password = decrypt(s.passwordEnc) ?: return@mapNotNull null
            LapiProfile(s.id, s.name, s.url, s.machineId, password, s.metricsUrl)
        }
    }

    suspend fun activeId(): String? {
        migrateLegacy()
        return context.dataStore.data.first()[activeKey]
    }

    suspend fun setActive(id: String?) {
        context.dataStore.edit { if (id == null) it.remove(activeKey) else it[activeKey] = id }
    }

    suspend fun upsert(profile: LapiProfile) {
        val entry = StoredProfile(
            profile.id, profile.name, profile.url, profile.machineId,
            encrypt(profile.password), profile.metricsUrl?.takeIf { it.isNotBlank() },
        )
        context.dataStore.edit { prefs ->
            val list = decodeList(prefs[profilesKey]).filterNot { it.id == profile.id } + entry
            prefs[profilesKey] = json.encodeToString(listSerializer, list)
        }
    }

    suspend fun remove(id: String) {
        context.dataStore.edit { prefs ->
            val list = decodeList(prefs[profilesKey]).filterNot { it.id == id }
            prefs[profilesKey] = json.encodeToString(listSerializer, list)
            if (prefs[activeKey] == id) {
                val next = list.firstOrNull()?.id
                if (next == null) prefs.remove(activeKey) else prefs[activeKey] = next
            }
        }
    }

    private suspend fun stored(): List<StoredProfile> = decodeList(context.dataStore.data.first()[profilesKey])

    private fun decodeList(raw: String?): List<StoredProfile> =
        raw?.let { runCatching { json.decodeFromString(listSerializer, it) }.getOrNull() }.orEmpty()

    private suspend fun migrateLegacy() {
        context.dataStore.edit { prefs ->
            val url = prefs[legacyUrlKey] ?: return@edit
            val machine = prefs[legacyMachineKey]
            val passwordEnc = prefs[legacyPasswordKey]
            if (machine != null && passwordEnc != null && decrypt(passwordEnc) != null) {
                val entry = StoredProfile(
                    id = LapiProfile.newId(),
                    name = LapiProfile.defaultName(url),
                    url = url,
                    machineId = machine,
                    passwordEnc = passwordEnc,
                    metricsUrl = prefs[legacyMetricsKey],
                )
                prefs[profilesKey] = json.encodeToString(listSerializer, decodeList(prefs[profilesKey]) + entry)
                prefs[activeKey] = entry.id
            }
            listOf(legacyUrlKey, legacyMachineKey, legacyPasswordKey, legacyMetricsKey).forEach { prefs.remove(it) }
        }
    }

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
