package dev.filippo.groove.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.request.ImageRequest
import coil3.toBitmap
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

actual fun ImageRequest.Builder.readablePixels(): ImageRequest.Builder = this

actual fun coil3.Image.toImageBitmap(): ImageBitmap = toBitmap().asComposeImageBitmap()

actual fun hourOfDay(): Int = LocalDateTime.now().hour

actual fun todayLabel(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM"))
