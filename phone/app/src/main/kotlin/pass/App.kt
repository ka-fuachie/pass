package pass

import android.app.Application

class App : Application() {
    lateinit var core: Core
        private set

    override fun onCreate() {
        super.onCreate()
        core = Core(this)
    }
}

val android.content.Context.core: Core get() = (applicationContext as App).core
