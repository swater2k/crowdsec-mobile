package tech.robben.csmobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

class ProfileManager(private val context: Context, private val store: SecureStore) {

    private val backends = ConcurrentHashMap<String, CrowdSecBackend>()
    private val loadLock = Mutex()
    @Volatile private var loaded = false

    private val _profiles = MutableStateFlow<List<LapiProfile>>(emptyList())
    val profiles: StateFlow<List<LapiProfile>> = _profiles.asStateFlow()

    private val _active = MutableStateFlow<LapiProfile?>(null)
    val active: StateFlow<LapiProfile?> = _active.asStateFlow()

    suspend fun ensureLoaded(): List<LapiProfile> = loadLock.withLock {
        if (!loaded) reload()
        _profiles.value
    }

    private suspend fun reload() {
        val all = store.profiles()
        val activeId = store.activeId()
        _profiles.value = all
        _active.value = all.firstOrNull { it.id == activeId } ?: all.firstOrNull()
        loaded = true
    }

    fun backendFor(profile: LapiProfile): CrowdSecBackend =
        backends.getOrPut(profile.id) {
            if (profile.isDemo) DemoBackend() else LapiBackend(context, profile)
        }.also { (it as? LapiBackend)?.update(profile) }

    suspend fun profile(id: String): LapiProfile? = ensureLoaded().firstOrNull { it.id == id }

    /** Does a login first and saves the profile only if the login is successful. */
    suspend fun add(profile: LapiProfile) {
        checkCredentials(profile)
        loadLock.withLock {
            store.upsert(profile)
            store.setActive(profile.id)
            reload()
        }
    }

    /** Does a login first if the URL, the machine or the password changed. */
    suspend fun update(profile: LapiProfile) {
        val old = profile(profile.id)
        val credentialsChanged = old == null || old.url != profile.url ||
            old.machineId != profile.machineId || old.password != profile.password
        if (credentialsChanged) checkCredentials(profile)
        loadLock.withLock {
            store.upsert(profile)
            reload()
        }
        (backends[profile.id] as? LapiBackend)?.update(profile)
    }

    suspend fun addDemo(name: String) {
        val existing = ensureLoaded().firstOrNull { it.isDemo }
        if (existing != null) {
            setActive(existing.id)
            return
        }
        add(
            LapiProfile(
                id = LapiProfile.newId(),
                name = name,
                url = LapiProfile.DEMO_URL,
                machineId = "demo",
                password = "demo",
                metricsUrl = LapiProfile.DEMO_METRICS_URL,
            ),
        )
    }

    private suspend fun checkCredentials(profile: LapiProfile) {
        if (!profile.isDemo) LapiBackend(context, profile).use { it.verify() }
    }

    suspend fun setActive(id: String) {
        loadLock.withLock {
            store.setActive(id)
            reload()
        }
    }

    suspend fun remove(id: String) {
        loadLock.withLock {
            store.remove(id)
            backends.remove(id)
            reload()
        }
    }
}
