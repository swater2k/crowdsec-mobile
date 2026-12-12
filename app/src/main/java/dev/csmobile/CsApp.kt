package dev.csmobile

import android.app.Application
import android.content.Context
import dev.csmobile.data.CrowdSecApi
import dev.csmobile.data.SecureStore
import dev.csmobile.data.SessionHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Minimal manual DI – enough for an app of this size. */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val store = SecureStore(context)
    val session = SessionHolder(store, appScope)
    val api = CrowdSecApi(session)
}

class CsApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
