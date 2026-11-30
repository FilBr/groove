package dev.filippo.groove.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import dev.filippo.groove.GrooveCore
import kotlin.reflect.KProperty

enum class SwipeChoice(val id: String, val label: String) {
    Queue("queue", "Add to queue"), Next("next", "Play next"), Favourite("favourite", "Favourite"),
    Playlist("playlist", "Add to playlist"), None("none", "Nothing"),
}

enum class AccentChoice(val id: String, val label: String, val color: Color?) {
    Art("art", "From album art", null),
    Rose("rose", "Rose", Color(0xFFFF5A7A)), Coral("coral", "Coral", Color(0xFFFF7A45)), Amber("amber", "Amber", Color(0xFFF5B83D)),
    Lime("lime", "Lime", Color(0xFF9BD84A)), Mint("mint", "Mint", Color(0xFF3DDC97)), Teal("teal", "Teal", Color(0xFF2BC7C9)),
    Sky("sky", "Sky", Color(0xFF4DA3FF)), Violet("violet", "Violet", Color(0xFF9B7BFF)), Pink("pink", "Pink", Color(0xFFF06FCF)),
}

enum class CoverSize(val id: String, val label: String, val scale: Float) {
    Full("full", "Full width", 1f), Medium("medium", "Medium", 0.85f), Small("small", "Small", 0.7f),
}

enum class BackgroundStyle(val id: String, val label: String) {
    Moving("moving", "Moving colours"), Still("still", "Still colours"), Dark("dark", "Plain dark"),
}

enum class TextSize(val id: String, val label: String, val scale: Float) {
    Small("small", "Smaller", 0.9f), Default("default", "Default", 1f), Large("large", "Larger", 1.12f),
}

enum class HomeSection(val id: String, val label: String) {
    Featured("featured", "Featured album"), Newest("newest", "Recently Added"), Recent("recent", "Recently Played"),
    Discover("discover", "From Discover"), Frequent("frequent", "Most Played"), Random("random", "Discover albums"),
}

enum class AlbumSort(val id: String, val label: String) {
    Name("alphabeticalByName", "Title"), Artist("alphabeticalByArtist", "Artist"), Newest("newest", "Recently added"),
    Recent("recent", "Recently played"), Frequent("frequent", "Most played"),
}

/** A setting saved on this device; setting it back to [default] removes the stored value. */
class Pref<T>(private val core: GrooveCore, private val key: String, val default: T, parse: (String) -> T?, private val format: (T) -> String) {
    private var state by mutableStateOf(core.setting(key)?.let(parse) ?: default)
    val value: T get() = state
    val isDefault: Boolean get() = state == default
    operator fun getValue(thisRef: Any?, property: KProperty<*>): T = state
    operator fun setValue(thisRef: Any?, property: KProperty<*>, value: T) = set(value)
    fun set(value: T) {
        state = value
        core.saveSetting(key, if (value == default) null else format(value))
    }
    fun reset() = set(default)
}

/** Display and gesture preferences for the Compose apps. */
class Prefs(private val core: GrooveCore) {
    private fun <E : Enum<E>> choice(key: String, default: E, entries: List<E>, id: (E) -> String) =
        Pref(core, key, default, { s -> entries.firstOrNull { id(it) == s } }, id)
    private fun flag(key: String, default: Boolean) = Pref(core, key, default, { it == "1" }, { if (it) "1" else "0" })
    private fun <E : Enum<E>> list(key: String, default: List<E>, entries: List<E>, id: (E) -> String) =
        Pref(core, key, default, { s -> s.split(",").mapNotNull { p -> entries.firstOrNull { id(it) == p } }.distinct() }, { it.joinToString(",") { e -> id(e) } })

    val swipeLeftPref = choice("swipeLeft", SwipeChoice.Queue, SwipeChoice.entries) { it.id }
    val swipeRightPref = choice("swipeRight", SwipeChoice.None, SwipeChoice.entries) { it.id }
    val lyricsPreviewPref = flag("lyricsPreview", true)
    val coverSizePref = choice("coverSize", CoverSize.Full, CoverSize.entries) { it.id }
    val backgroundPref = choice("background", BackgroundStyle.Moving, BackgroundStyle.entries) { it.id }
    val accentPref = choice("accent", AccentChoice.Art, AccentChoice.entries) { it.id }
    val homeSectionsPref = list("homeSections", HomeSection.entries, HomeSection.entries) { it.id }
    val librarySectionPref = choice("librarySection", LibrarySection.Albums, LibrarySection.entries) { it.name.lowercase() }
    val albumSortPref = choice("albumSort", AlbumSort.Name, AlbumSort.entries) { it.id }
    val tabsPref = list("tabs", Tab.entries, Tab.entries) { it.name.lowercase() }
    val serifPref = flag("serif", true)
    val textSizePref = choice("textSize", TextSize.Default, TextSize.entries) { it.id }
    val compactPref = flag("compact", false)
    val tapPlaysOnlySongPref = flag("tapPlaysOnlySong", false)
    val sidebarCompactPref = flag("sidebarCompact", false)
    val playlistsExpandedPref = flag("playlistsExpanded", true)

    var swipeLeft by swipeLeftPref
    var swipeRight by swipeRightPref
    var lyricsPreview by lyricsPreviewPref
    var coverSize by coverSizePref
    var background by backgroundPref
    var accent by accentPref
    var homeSections by homeSectionsPref
    var librarySection by librarySectionPref
    var albumSort by albumSortPref
    var serif by serifPref
    var textSize by textSizePref
    var compact by compactPref
    var tapPlaysOnlySong by tapPlaysOnlySongPref
    var sidebarCompact by sidebarCompactPref
    var playlistsExpanded by playlistsExpandedPref

    /** Tabs in their saved order; Settings is always kept so it can't be hidden away. */
    var tabs: List<Tab>
        get() = tabsPref.value.let { if (Tab.Settings in it) it else it + Tab.Settings }
        set(value) = tabsPref.set(value)
}

/** The prefs read by theme-level helpers that have no [AppState] at hand. */
internal var activePrefs by mutableStateOf<Prefs?>(null)
