package dev.filippo.groove.ui

import androidx.compose.runtime.Composable
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

@Composable
actual fun rememberLinkSharer(): (subject: String, link: String) -> Boolean = { _, link ->
    runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(link), null) }
    false
}
