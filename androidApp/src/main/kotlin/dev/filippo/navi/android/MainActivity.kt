package dev.filippo.navi.android

import android.Manifest
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import dev.filippo.navi.ui.App
import dev.filippo.navi.ui.AppColors

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = (application as NaviApplication).app
        val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            (application as NaviApplication).watchNetwork()
        }
        app.requestWifiName = {
            askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        setContent {
            BackHandler(enabled = app.canGoBack) { app.back() }
            Box(Modifier.fillMaxSize().background(AppColors.background)) {
                App(app)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as NaviApplication).app.core.foreground = true
        // The Wi-Fi name is only readable in the foreground, so read it again on return.
        (application as NaviApplication).watchNetwork()
    }

    override fun onStop() {
        super.onStop()
        (application as NaviApplication).app.core.foreground = false
    }
}
