package dev.filippo.groove.desktop.linux

import dev.filippo.groove.GrooveCore
import dev.filippo.groove.NowPlaying
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicLong
import javax.imageio.ImageIO

/** Pure state driving the StatusNotifierItem tooltip and dbusmenu layout. */
data class LinuxTrayState(
    val trackTitle: String,
    val hasTrack: Boolean,
    val playing: Boolean,
    val windowVisible: Boolean,
) {
    companion object {
        fun from(now: NowPlaying, windowVisible: Boolean): LinuxTrayState {
            val song = now.current
            val label = song?.let { s ->
                listOfNotNull(s.title.takeIf { it.isNotBlank() }, s.artist?.takeIf { it.isNotBlank() })
                    .joinToString(" — ")
                    .ifEmpty { "Groove" }
            } ?: "Nothing playing"
            return LinuxTrayState(
                trackTitle = label,
                hasTrack = song != null,
                playing = now.playing,
                windowVisible = windowVisible,
            )
        }
    }
}

class TrayPixmap(
    @field:Position(0) @JvmField val width: Int,
    @field:Position(1) @JvmField val height: Int,
    @field:Position(2) @JvmField val data: ByteArray,
) : Struct()

class TrayToolTip(
    @field:Position(0) @JvmField val iconName: String,
    @field:Position(1) @JvmField val iconPixmap: List<TrayPixmap>,
    @field:Position(2) @JvmField val title: String,
    @field:Position(3) @JvmField val description: String,
) : Struct()

class MenuLayoutNode(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val properties: Map<String, Variant<*>>,
    @field:Position(2) @JvmField val children: List<Variant<*>>,
) : Struct()

class MenuLayoutReply<A, B>(
    @field:Position(0) @JvmField val revision: A,
    @field:Position(1) @JvmField val layout: B,
) : Tuple()

class MenuGroupProperty(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val properties: Map<String, Variant<*>>,
) : Struct()

class MenuEvent(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val eventId: String,
    @field:Position(2) @JvmField val data: Variant<*>,
    @field:Position(3) @JvmField val timestamp: UInt32,
) : Struct()

class AboutToShowGroupReply<A, B>(
    @field:Position(0) @JvmField val updatesNeeded: A,
    @field:Position(1) @JvmField val idErrors: B,
) : Tuple()

@DBusInterfaceName("org.kde.StatusNotifierWatcher")
interface StatusNotifierWatcher : DBusInterface {
    fun RegisterStatusNotifierItem(service: String)
}

@DBusInterfaceName("org.kde.StatusNotifierItem")
interface StatusNotifierItem : DBusInterface {
    fun ContextMenu(x: Int, y: Int)
    fun Activate(x: Int, y: Int)
    fun SecondaryActivate(x: Int, y: Int)
    fun Scroll(delta: Int, orientation: String)

    class NewTitle(path: String) : DBusSignal(path)
    class NewIcon(path: String) : DBusSignal(path)
    class NewToolTip(path: String) : DBusSignal(path)
    class NewStatus(path: String, val status: String) : DBusSignal(path, status)
}

@DBusInterfaceName("com.canonical.dbusmenu")
interface DbusMenu : DBusInterface {
    fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): MenuLayoutReply<UInt32, MenuLayoutNode>
    fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<MenuGroupProperty>
    fun GetProperty(id: Int, name: String): Variant<*>
    fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32)
    fun EventGroup(events: List<MenuEvent>): List<Int>
    fun AboutToShow(id: Int): Boolean
    fun AboutToShowGroup(ids: List<Int>): AboutToShowGroupReply<List<Int>, List<Int>>

    class LayoutUpdated(path: String, val revision: UInt32, val parent: Int) : DBusSignal(path, revision, parent)
}

/** Wayland/X11 system tray using StatusNotifierItem + dbusmenu over session D-Bus. */
class LinuxTray private constructor(
    private val connection: DBusConnection,
    private val busName: String,
    private val core: GrooveCore,
    private val onToggleWindow: () -> Unit,
    private val onQuit: () -> Unit,
    initialVisible: Boolean,
) : AutoCloseable {
    private val revision = AtomicLong(1L)
    private val pixmaps: List<TrayPixmap> = loadIconPixmaps()
    private var watchJob: Job? = null
    @Volatile private var windowVisible: Boolean = initialVisible
    @Volatile private var state: LinuxTrayState = LinuxTrayState.from(core.nowPlaying.value, initialVisible)

    private val item = object : StatusNotifierItem, Properties {
        override fun getObjectPath(): String = ITEM_PATH
        override fun ContextMenu(x: Int, y: Int) = Unit
        override fun Activate(x: Int, y: Int) = onToggleWindow()
        override fun SecondaryActivate(x: Int, y: Int) = dispatch { core.toggle() }
        override fun Scroll(delta: Int, orientation: String) = Unit

        @Suppress("UNCHECKED_CAST")
        override fun <A> Get(interfaceName: String, propertyName: String): A {
            val value = GetAll(interfaceName)[propertyName]
                ?: throw IllegalArgumentException("Unknown property $interfaceName.$propertyName")
            return value as A
        }

        override fun <A> Set(interfaceName: String, propertyName: String, value: A) = Unit

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> {
            if (interfaceName != ITEM_IFACE) return emptyMap()
            return mapOf(
                "Category" to Variant("ApplicationStatus"),
                "Id" to Variant("groove"),
                "Title" to Variant("Groove"),
                "Status" to Variant("Active"),
                "WindowId" to Variant(UInt32(0)),
                "IconName" to Variant(""),
                "IconPixmap" to Variant(pixmaps, "a(iiay)"),
                "OverlayIconName" to Variant(""),
                "OverlayIconPixmap" to Variant(emptyList<TrayPixmap>(), "a(iiay)"),
                "AttentionIconName" to Variant(""),
                "AttentionIconPixmap" to Variant(emptyList<TrayPixmap>(), "a(iiay)"),
                "AttentionMovieName" to Variant(""),
                "ToolTip" to Variant(TrayToolTip("", emptyList(), "Groove", state.trackTitle), "(sa(iiay)ss)"),
                "ItemIsMenu" to Variant(false),
                "Menu" to Variant(DBusPath(MENU_PATH)),
            )
        }
    }

    private val menu = object : DbusMenu, Properties {
        override fun getObjectPath(): String = MENU_PATH

        override fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): MenuLayoutReply<UInt32, MenuLayoutNode> {
            val rev = UInt32(revision.get())
            if (parentId != 0) {
                val props = itemProperties(parentId)
                return MenuLayoutReply(rev, MenuLayoutNode(parentId, props, emptyList()))
            }
            val children = if (recursionDepth == 0) emptyList() else menuItemIds.map { id ->
                Variant(MenuLayoutNode(id, itemProperties(id), emptyList()), "(ia{sv}av)")
            }
            val root = MenuLayoutNode(
                id = 0,
                properties = mapOf("children-display" to Variant("submenu")),
                children = children,
            )
            return MenuLayoutReply(rev, root)
        }

        override fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<MenuGroupProperty> {
            val requested = if (ids.isEmpty()) listOf(0) + menuItemIds else ids
            return requested.map { id -> MenuGroupProperty(id, itemProperties(id)) }
        }

        override fun GetProperty(id: Int, name: String): Variant<*> =
            itemProperties(id)[name] ?: Variant("")

        override fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32) {
            if (eventId != "clicked") return
            when (id) {
                ID_PLAY_PAUSE -> dispatch { core.toggle() }
                ID_PREVIOUS -> dispatch { core.previous() }
                ID_NEXT -> dispatch { core.next() }
                ID_TOGGLE_WINDOW -> onToggleWindow()
                ID_QUIT -> onQuit()
            }
        }

        override fun EventGroup(events: List<MenuEvent>): List<Int> {
            for (ev in events) Event(ev.id, ev.eventId, ev.data, ev.timestamp)
            return emptyList()
        }

        override fun AboutToShow(id: Int): Boolean = false

        override fun AboutToShowGroup(ids: List<Int>): AboutToShowGroupReply<List<Int>, List<Int>> =
            AboutToShowGroupReply(emptyList(), emptyList())

        @Suppress("UNCHECKED_CAST")
        override fun <A> Get(interfaceName: String, propertyName: String): A {
            val value = GetAll(interfaceName)[propertyName]
                ?: throw IllegalArgumentException("Unknown property $interfaceName.$propertyName")
            return value as A
        }

        override fun <A> Set(interfaceName: String, propertyName: String, value: A) = Unit

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> {
            if (interfaceName != MENU_IFACE) return emptyMap()
            return mapOf(
                "Version" to Variant(UInt32(3)),
                "TextDirection" to Variant("ltr"),
                "Status" to Variant("normal"),
                "IconThemePath" to Variant(emptyList<String>(), "as"),
            )
        }
    }

    init {
        connection.exportObject(ITEM_PATH, item)
        connection.exportObject(MENU_PATH, menu)
        connection.requestBusName(busName)
        val watcher = connection.getRemoteObject(WATCHER_BUS, WATCHER_PATH, StatusNotifierWatcher::class.java)
        watcher.RegisterStatusNotifierItem(busName)
        watchJob = core.scope.launch {
            core.nowPlaying.collect { now -> update(now, windowVisible) }
        }
    }

    fun setWindowVisible(visible: Boolean) {
        if (windowVisible == visible) return
        windowVisible = visible
        update(core.nowPlaying.value, visible)
    }

    private fun update(now: NowPlaying, visible: Boolean) {
        val next = LinuxTrayState.from(now, visible)
        if (next == state) return
        val tooltipChanged = next.trackTitle != state.trackTitle
        state = next
        val rev = UInt32(revision.incrementAndGet())
        runCatching { connection.sendMessage(DbusMenu.LayoutUpdated(MENU_PATH, rev, 0)) }
        if (tooltipChanged) runCatching { connection.sendMessage(StatusNotifierItem.NewToolTip(ITEM_PATH)) }
    }

    private fun itemProperties(id: Int): Map<String, Variant<*>> {
        val s = state
        return when (id) {
            0 -> mapOf("children-display" to Variant("submenu"))
            ID_TRACK -> mapOf("label" to Variant(s.trackTitle), "enabled" to Variant(false))
            ID_SEP_1, ID_SEP_2 -> mapOf("type" to Variant("separator"))
            ID_PLAY_PAUSE -> mapOf("label" to Variant(if (s.playing) "Pause" else "Play"), "enabled" to Variant(s.hasTrack))
            ID_PREVIOUS -> mapOf("label" to Variant("Previous"), "enabled" to Variant(s.hasTrack))
            ID_NEXT -> mapOf("label" to Variant("Next"), "enabled" to Variant(s.hasTrack))
            ID_TOGGLE_WINDOW -> mapOf("label" to Variant(if (s.windowVisible) "Hide Groove" else "Show Groove"), "enabled" to Variant(true))
            ID_QUIT -> mapOf("label" to Variant("Quit Groove"), "enabled" to Variant(true))
            else -> emptyMap()
        }
    }

    private fun dispatch(block: () -> Unit) {
        core.scope.launch { runCatching(block) }
    }

    override fun close() {
        watchJob?.cancel()
        runCatching { connection.releaseBusName(busName) }
        runCatching { connection.unExportObject(MENU_PATH) }
        runCatching { connection.unExportObject(ITEM_PATH) }
        runCatching { connection.disconnect() }
    }

    companion object {
        private const val WATCHER_BUS = "org.kde.StatusNotifierWatcher"
        private const val WATCHER_PATH = "/StatusNotifierWatcher"
        private const val ITEM_PATH = "/StatusNotifierItem"
        private const val ITEM_IFACE = "org.kde.StatusNotifierItem"
        private const val MENU_PATH = "/MenuBar"
        private const val MENU_IFACE = "com.canonical.dbusmenu"

        private const val ID_TRACK = 1
        private const val ID_SEP_1 = 2
        private const val ID_PLAY_PAUSE = 3
        private const val ID_PREVIOUS = 4
        private const val ID_NEXT = 5
        private const val ID_SEP_2 = 6
        private const val ID_TOGGLE_WINDOW = 7
        private const val ID_QUIT = 8
        private val menuItemIds = listOf(ID_TRACK, ID_SEP_1, ID_PLAY_PAUSE, ID_PREVIOUS, ID_NEXT, ID_SEP_2, ID_TOGGLE_WINDOW, ID_QUIT)

        /** Registers with `org.kde.StatusNotifierWatcher` when a tray host is active; returns null otherwise. */
        fun start(
            core: GrooveCore,
            windowVisible: Boolean,
            onToggleWindow: () -> Unit,
            onQuit: () -> Unit,
        ): LinuxTray? = runCatching {
            val conn = DBusConnectionBuilder.forSessionBus().withShared(false).build()
            try {
                val dbus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
                if (!dbus.NameHasOwner(WATCHER_BUS)) {
                    conn.disconnect()
                    return null
                }
                val watcherProps = conn.getRemoteObject(WATCHER_BUS, WATCHER_PATH, Properties::class.java)
                val hostRegistered = runCatching {
                    watcherProps.Get<Boolean>(WATCHER_BUS, "IsStatusNotifierHostRegistered")
                }.getOrDefault(true)
                if (!hostRegistered) {
                    conn.disconnect()
                    return null
                }
                val busName = "org.kde.StatusNotifierItem-${ProcessHandle.current().pid()}-1"
                LinuxTray(conn, busName, core, onToggleWindow, onQuit, windowVisible)
            } catch (e: Throwable) {
                runCatching { conn.disconnect() }
                throw e
            }
        }.getOrNull()

        private fun loadIconPixmaps(): List<TrayPixmap> = runCatching {
            val stream = LinuxTray::class.java.getResourceAsStream("/groove.png") ?: return emptyList()
            val source = stream.use(ImageIO::read) ?: return emptyList()
            listOf(24, 32, 48).map { size -> encodeArgb32(source, size) }
        }.getOrDefault(emptyList())

        private fun encodeArgb32(source: BufferedImage, size: Int): TrayPixmap {
            val scaled = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
            val g = scaled.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.drawImage(source, 0, 0, size, size, null)
            g.dispose()
            val pixels = IntArray(size * size)
            scaled.getRGB(0, 0, size, size, pixels, 0, size)
            val bytes = ByteArray(pixels.size * 4)
            for (i in pixels.indices) {
                val argb = pixels[i]
                val o = i * 4
                bytes[o] = ((argb ushr 24) and 0xFF).toByte()
                bytes[o + 1] = ((argb ushr 16) and 0xFF).toByte()
                bytes[o + 2] = ((argb ushr 8) and 0xFF).toByte()
                bytes[o + 3] = (argb and 0xFF).toByte()
            }
            return TrayPixmap(size, size, bytes)
        }
    }
}
