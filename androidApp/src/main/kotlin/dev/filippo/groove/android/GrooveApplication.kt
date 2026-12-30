package dev.filippo.groove.android

import android.app.Application
import android.content.ComponentName
import android.net.ConnectivityManager
import android.Manifest
import android.content.pm.PackageManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.filippo.groove.GrooveCore
import dev.filippo.groove.ui.AppState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class GrooveApplication : Application() {
    lateinit var engine: ExoEngine
        private set
    lateinit var app: AppState
        private set

    fun coreOrNull(): GrooveCore? = if (::app.isInitialized) app.core else null

    // Keeps the playback service bound so it can go foreground whenever playback starts.
    private var controller: ListenableFuture<MediaController>? = null

    override fun onCreate() {
        super.onCreate()
        engine = ExoEngine(this) { app.core.credentials.value?.headers.orEmpty() }
        val core = GrooveCore(
            store = PrefsStore(this),
            engine = engine,
            platform = "android",
            defaultDeviceName = android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.DEVICE_NAME) ?: Build.MODEL,
            scope = MainScope(),
            cache = dev.filippo.groove.platform.FileCache(java.io.File(cacheDir, "api")),
            libraryDbPath = java.io.File(filesDir, "library.db").apply { parentFile?.mkdirs() }.path,
        )
        core.downloads.enable(java.io.File(getExternalFilesDir(null) ?: filesDir, "downloads").path)
        // The old ExoPlayer stream cache, replaced by the shared song cache.
        java.io.File(cacheDir, "streams").takeIf { it.exists() }?.let { Thread { it.deleteRecursively() }.start() }
        core.resumeLastSession()
        core.startBackgroundSync()
        val pkg = packageManager.getPackageInfo(packageName, 0)
        @Suppress("DEPRECATION") val build = if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong()
        app = AppState(core, "${pkg.versionName} ($build)")
        val waveforms = Waveforms(this, core)
        app.waveform = { waveforms.get(it) }
        app.onClearImageCache = {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                CoverContentProvider.clearCache(this@GrooveApplication)
            }
        }
        app.updatesEnabled = BuildConfig.IN_APP_UPDATES_ENABLED
        app.updateDownloadDir = java.io.File(cacheDir, "updates").path
        app.onInstallUpdate = { path -> installUpdateApk(path) }
        if (BuildConfig.IN_APP_UPDATES_ENABLED) core.updater.checkOnLaunch(app.version)
        watchNetwork(core)
        watchSystemVolume(core)
        keepAwakeWhileCasting(core)
        watchHomeWidget(core)
        // Wi-Fi drops broadcasts without it, so other Groove devices at home couldn't find this one.
        getSystemService(WifiManager::class.java).createMulticastLock("groove:devices").apply { setReferenceCounted(false) }.acquire()
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** Re-checks the server address on network changes and reports the Wi-Fi name; call again once Location is granted. */
    fun watchNetwork(core: GrooveCore = app.core) {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        networkCallback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        val main = Handler(Looper.getMainLooper())
        val located = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val callback = if (Build.VERSION.SDK_INT >= 31) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onAvailable(network: Network) { main.post { core.networkChanged() } }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val name = wifiName(caps, located)
                    val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    main.post { core.wifiChanged(name); core.meteredChanged(metered) }
                }
                override fun onLost(network: Network) { main.post { core.wifiChanged("") } }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { main.post { core.networkChanged() } }
                @Suppress("DEPRECATION")
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val name = when {
                        !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> ""
                        !located -> null
                        else -> getSystemService(WifiManager::class.java).connectionInfo?.ssid?.let(::cleanSsid)
                    }
                    val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    main.post { core.wifiChanged(name); core.meteredChanged(metered) }
                }
                override fun onLost(network: Network) { main.post { core.wifiChanged("") } }
            }
        }
        networkCallback = callback
        connectivity.registerDefaultNetworkCallback(callback)
    }

    private fun wifiName(caps: NetworkCapabilities, located: Boolean): String? {
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return ""
        if (!located || Build.VERSION.SDK_INT < 29) return null
        // Behind a VPN the default network carries no WifiInfo, so ask the Wi-Fi itself.
        @Suppress("DEPRECATION")
        return (caps.transportInfo as? WifiInfo)?.ssid?.let(::cleanSsid)
            ?: getSystemService(WifiManager::class.java).connectionInfo?.ssid?.let(::cleanSsid)
    }

    /** "\"Home\"" → Home; Android redacts the name as "<unknown ssid>" without Location access. */
    private fun cleanSsid(raw: String): String? = raw.removeSurrounding("\"").takeIf { it.isNotBlank() && it != WifiManager.UNKNOWN_SSID.removeSurrounding("\"") && it != "<unknown ssid>" }

    /** Reports Android media volume to Continuity peers and applies remote volume changes to STREAM_MUSIC. */
    private fun watchSystemVolume(core: GrooveCore) {
        val am = getSystemService(android.media.AudioManager::class.java) ?: return
        fun readPercent(): Int {
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            return kotlin.math.round((cur * 100f) / max).toInt().coerceIn(0, 100)
        }
        core.bindLocalVolume(readPercent()) { percent ->
            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val target = kotlin.math.round((percent.coerceIn(0, 100) / 100f) * max).toInt().coerceIn(0, max)
            runCatching { am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, 0) }
            core.reportLocalVolume(readPercent())
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                val stream = intent?.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", android.media.AudioManager.STREAM_MUSIC)
                if (stream == android.media.AudioManager.STREAM_MUSIC) core.reportLocalVolume(readPercent())
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            receiver,
            android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /** ExoPlayer is idle while a speaker plays, so the CPU and Wi-Fi are held here for the polling. */
    @Suppress("DEPRECATION")
    private fun keepAwakeWhileCasting(core: GrooveCore) {
        val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "groove:cast").apply { setReferenceCounted(false) }
        val wifi = getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "groove:cast").apply { setReferenceCounted(false) }
        MainScope().launch {
            combine(core.cast.active, core.player.state) { target, s -> target != null && s.playing }.distinctUntilChanged().collect { on ->
                if (on) { wake.acquire(); wifi.acquire() } else { wake.release(); wifi.release() }
            }
        }
    }

    private fun watchHomeWidget(core: GrooveCore) {
        var lastCoverArt: String? = null
        var lastBitmap: android.graphics.Bitmap? = null
        MainScope().launch {
            core.nowPlaying
                .distinctUntilChanged { a, b -> a.current?.id == b.current?.id && a.current?.coverArt == b.current?.coverArt && a.playing == b.playing }
                .collect { now ->
                    if (!GrooveWidgetProvider.hasActiveWidgets(this@GrooveApplication)) return@collect
                    val cover = now.current?.coverArt
                    if (cover != lastCoverArt) {
                        lastCoverArt = cover
                        lastBitmap = cover?.let { runCatching { dev.filippo.groove.ui.loadSessionCover(this@GrooveApplication, core, it, 300) }.getOrNull() }
                    }
                    GrooveWidgetProvider.updateAll(this@GrooveApplication, now, lastBitmap)
                }
        }
    }

    private fun installUpdateApk(path: String) {
        val file = java.io.File(path).takeIf { it.isFile } ?: return
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }.onFailure { app.showMessage("Couldn't open package installer.") }
    }
}
