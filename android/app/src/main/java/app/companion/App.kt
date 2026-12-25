package app.companion

import android.app.Application

class App : Application() {
    lateinit var store: PairingStore
    lateinit var link: ConnectionManager
    override fun onCreate() {
        super.onCreate()
        store = PairingStore(this)
        link = ConnectionManager(this, store)
    }
}
