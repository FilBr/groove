package dev.filippo.groove.ui

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

actual fun ImageRequest.Builder.readablePixels(): ImageRequest.Builder = allowHardware(false)

actual fun coil3.Image.toImageBitmap(): ImageBitmap = toBitmap().asImageBitmap()

actual fun hourOfDay(): Int = LocalDateTime.now().hour

actual fun todayLabel(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM"))

actual fun isAndroidPlatform(): Boolean = true

actual fun supportsDynamicColor(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
actual fun platformDynamicColorScheme(): ColorScheme? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(LocalContext.current) else null
