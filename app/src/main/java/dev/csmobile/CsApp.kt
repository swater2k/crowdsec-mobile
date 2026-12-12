package dev.csmobile

import android.app.Application
import android.content.Context
import dev.csmobile.data.LapiBackend
import dev.csmobile.data.SecureStore

/** Minimal manual DI – enough for an app of this size. */
class AppContainer(context: Context) {
    val store = SecureStore(context)
    val lapi = LapiBackend(store)
}

class CsApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
