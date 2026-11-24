package dev.filippo.navi.android

import android.app.Application
import android.content.ComponentName
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.filippo.navi.NaviCore
import dev.filippo.navi.ui.AppState
import kotlinx.coroutines.MainScope

class NaviApplication : Application() {
    lateinit var engine: ExoEngine
        private set
    lateinit var app: AppState
        private set

    // Keeps the playback service bound so it can go foreground whenever playback starts.
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate() {
        super.onCreate()
        engine = ExoEngine(this) { app.core.credentials.value?.headers.orEmpty() }
        val core = NaviCore(
            store = PrefsStore(this),
            engine = engine,
            platform = "android",
            defaultDeviceName = android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.DEVICE_NAME) ?: Build.MODEL,
            scope = MainScope(),
        )
        core.resumeLastSession()
        val main = Handler(Looper.getMainLooper())
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { main.post { core.networkChanged() } }
        })
        app = AppState(core, engine.streamCache)
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }
}
