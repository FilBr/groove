package dev.filippo.groove.android

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.filippo.groove.ui.App
import dev.filippo.groove.ui.AppColors
import dev.filippo.groove.ui.Tab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var started = false
    private var pendingQrCallback: ((String) -> Unit)? = null

    // Without a secure lock screen the activity stays resumed with the screen off, so watch the screen too.
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateVisible()
    }

    private fun updateVisible() {
        val app = (application as GrooveApplication).app
        val visible = started && getSystemService(PowerManager::class.java).isInteractive
        app.visible = visible
        app.core.foreground = visible
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 31) {
            // The disc swells and fades into the app instead of cutting away.
            splashScreen.setOnExitAnimationListener { view ->
                view.iconView?.animate()?.scaleX(1.25f)?.scaleY(1.25f)?.setDuration(300)?.start()
                view.animate().alpha(0f).setDuration(300).withEndAction { view.remove() }.start()
            }
        }
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        enableEdgeToEdge()
        val app = (application as GrooveApplication).app
        val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            (application as GrooveApplication).watchNetwork()
        }
        app.requestWifiName = {
            askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        val scanQrLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val payload = result.data?.getStringExtra(QrScannerActivity.EXTRA_QR_PAYLOAD)
            val callback = pendingQrCallback
            pendingQrCallback = null
            if (result.resultCode == RESULT_OK && !payload.isNullOrBlank()) {
                callback?.invoke(payload)
            }
        }
        app.onScanQr = { onResult ->
            pendingQrCallback = onResult
            scanQrLauncher.launch(Intent(this, QrScannerActivity::class.java))
        }
        handleShortcutIntent(intent, app)
        setContent {
            var predictiveBackProgress by remember { mutableFloatStateOf(0f) }
            PredictiveBackHandler(enabled = app.canGoBack) { events ->
                try {
                    events.collect { event -> predictiveBackProgress = event.progress }
                    predictiveBackProgress = 0f
                    app.back()
                } catch (_: CancellationException) {
                    predictiveBackProgress = 0f
                }
            }
            Box(Modifier.fillMaxSize().background(AppColors.background)) {
                App(app, predictiveBackProgress = predictiveBackProgress)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShortcutIntent(intent, (application as GrooveApplication).app)
    }

    private fun handleShortcutIntent(intent: Intent?, app: dev.filippo.groove.ui.AppState) {
        when (intent?.action) {
            ACTION_SEARCH -> {
                app.playerOpen = false
                app.select(Tab.Search)
                app.focusSearch = true
            }
            ACTION_LIBRARY -> {
                app.playerOpen = false
                app.select(Tab.Library)
            }
            ACTION_SHUFFLE -> {
                app.playerOpen = false
                val core = app.core
                if (app.offline) {
                    core.playSongs(core.downloads.allSongs(), shuffle = true)
                } else {
                    val client = core.client.value ?: return
                    core.scope.launch { runCatching { core.playSongs(client.randomSongs(100)) } }
                }
            }
        }
    }

    companion object {
        const val ACTION_SEARCH = "dev.filippo.groove.action.SEARCH"
        const val ACTION_LIBRARY = "dev.filippo.groove.action.LIBRARY"
        const val ACTION_SHUFFLE = "dev.filippo.groove.action.SHUFFLE"
    }

    override fun onStart() {
        super.onStart()
        started = true
        updateVisible()
        // The Wi-Fi name is only readable in the foreground, so read it again on return.
        (application as GrooveApplication).watchNetwork()
    }

    override fun onStop() {
        super.onStop()
        started = false
        updateVisible()
    }

    override fun onDestroy() {
        unregisterReceiver(screen)
        super.onDestroy()
    }
}
