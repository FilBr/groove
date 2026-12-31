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

enum class HomeSection(val id: String, val label: String) {
    Featured("featured", "Just Added"),
    Newest("newest", "Recently Added"),
    Recent("recent", "Recently Played"),
    Made("made", "Made for You"),
    Releases("releases", "New Releases"),
    Frequent("frequent", "Most Played"),
    Random("random", "Discover");

    companion object {
        val shelfSections = listOf(Newest, Recent, Made, Releases, Frequent, Random)
    }
}

enum class AlbumSort(val id: String, val label: String) {
    Name("alphabeticalByName", "Title"), Artist("alphabeticalByArtist", "Artist"), Newest("newest", "Recently added"),
    Recent("recent", "Recently played"), Frequent("frequent", "Most played"),
}

enum class VisualStyle(val id: String, val label: String, val summary: String) {
    Editorial("editorial", "Editorial", "Serif headlines and drifting album-art colour wash."),
    Modern("modern", "Modern", "Crisp sans headlines and static album-art wash."),
    Minimal("minimal", "Minimal", "Crisp sans headlines on a plain dark canvas."),
}

enum class ShelfStyle(val id: String, val label: String) {
    Tiles("tiles", "Tiles"),
    Compact("compact", "Compact"),
    QuickGrid("quickGrid", "2-row grid"),
    Cards("cards", "Cards"),
    List("list", "List"),
}

enum class FeaturedStyle(val id: String, val label: String) {
    Banner("banner", "Banner"),
    Compact("compact", "Compact"),
    Poster("poster", "Large poster"),
}

enum class LibraryLayout(val id: String, val label: String) {
    Grid("grid", "Grid"),
    Compact("compact", "Compact"),
    List("list", "List"),
}

/** Curated combinations of VisualStyle + per-section Home & Library styles. */
enum class LayoutPreset(val id: String, val label: String, val summary: String) {
    Editorial(
        "editorial",
        "Editorial",
        "Serif headlines, drifting backdrop, classic poster shelves and grids.",
    ),
    QuickAccess(
        "quickAccess",
        "Quick Access",
        "Sans headlines, 2-row quick grids, horizontal Mix cards and compact grids.",
    ),
    Collector(
        "collector",
        "Collector",
        "Large featured poster, compact shelves, paged lists for recent & releases.",
    ),
    Minimalist(
        "minimalist",
        "Minimalist",
        "Plain dark canvas, sans headlines and clean scannable lists.",
    );

    val visualStyle: VisualStyle
        get() = when (this) {
            Editorial, Collector -> VisualStyle.Editorial
            QuickAccess -> VisualStyle.Modern
            Minimalist -> VisualStyle.Minimal
        }

    val featuredStyle: FeaturedStyle
        get() = when (this) {
            Editorial -> FeaturedStyle.Banner
            QuickAccess, Minimalist -> FeaturedStyle.Compact
            Collector -> FeaturedStyle.Poster
        }

    fun shelfStyle(section: HomeSection): ShelfStyle = when (this) {
        Editorial -> ShelfStyle.Tiles
        QuickAccess -> when (section) {
            HomeSection.Recent, HomeSection.Frequent -> ShelfStyle.QuickGrid
            HomeSection.Made -> ShelfStyle.Cards
            HomeSection.Newest -> ShelfStyle.Tiles
            else -> ShelfStyle.Compact
        }
        Collector -> when (section) {
            HomeSection.Recent, HomeSection.Releases -> ShelfStyle.List
            HomeSection.Made -> ShelfStyle.Cards
            else -> ShelfStyle.Compact
        }
        Minimalist -> when (section) {
            HomeSection.Recent, HomeSection.Releases, HomeSection.Frequent -> ShelfStyle.List
            else -> ShelfStyle.Compact
        }
    }

    fun libraryLayout(section: LibrarySection): LibraryLayout = when (this) {
        Editorial -> LibraryLayout.Grid
        QuickAccess -> if (section == LibrarySection.Playlists) LibraryLayout.List else LibraryLayout.Compact
        Collector -> if (section == LibrarySection.Artists) LibraryLayout.Compact else LibraryLayout.List
        Minimalist -> LibraryLayout.List
    }

    fun matches(visual: VisualStyle, styles: Map<String, String>): Boolean {
        if (visual != visualStyle) return false
        val feat = styles[HomeSection.Featured.id]?.let { id -> FeaturedStyle.entries.firstOrNull { it.id == id } } ?: FeaturedStyle.Banner
        if (feat != featuredStyle) return false
        for (s in HomeSection.shelfSections) {
            val cur = styles[s.id]?.let { id -> ShelfStyle.entries.firstOrNull { it.id == id } } ?: ShelfStyle.Tiles
            if (cur != shelfStyle(s)) return false
        }
        for (k in LibrarySection.layoutSections) {
            val cur = styles[k.name.lowercase()]?.let { id -> LibraryLayout.entries.firstOrNull { it.id == id } } ?: LibraryLayout.Grid
            if (cur != libraryLayout(k)) return false
        }
        return true
    }

    fun stylesMap(): Map<String, String> = buildMap {
        if (featuredStyle != FeaturedStyle.Banner) put(HomeSection.Featured.id, featuredStyle.id)
        for (s in HomeSection.shelfSections) {
            val v = shelfStyle(s)
            if (v != ShelfStyle.Tiles) put(s.id, v.id)
        }
        for (k in LibrarySection.layoutSections) {
            val v = libraryLayout(k)
            if (v != LibraryLayout.Grid) put(k.name.lowercase(), v.id)
        }
    }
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

enum class SongActivateAction(val id: String, val label: String) {
    List("list", "Plays the list from there"),
    Song("song", "Plays only that song"),
    Radio("radio", "Starts song radio"),
}

/** Display and gesture preferences for the Compose apps. */
class Prefs(private val core: GrooveCore) {
    private fun <E : Enum<E>> choice(key: String, default: E, entries: List<E>, id: (E) -> String) =
        Pref(core, key, default, { s -> entries.firstOrNull { id(it) == s } }, id)
    private fun flag(key: String, default: Boolean) = Pref(core, key, default, { it == "1" }, { if (it) "1" else "0" })
    private fun styleMap(key: String) = Pref(
        core, key, emptyMap<String, String>(),
        parse = { raw ->
            buildMap {
                raw.split(",").forEach { pair ->
                    val idx = pair.indexOf('=')
                    if (idx > 0 && idx < pair.lastIndex) put(pair.substring(0, idx), pair.substring(idx + 1))
                }
            }
        },
        format = { map -> map.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" } },
    )

    val swipeLeftPref = choice("swipeLeft", SwipeChoice.Queue, SwipeChoice.entries) { it.id }
    val swipeRightPref = choice("swipeRight", SwipeChoice.None, SwipeChoice.entries) { it.id }
    val lyricsPreviewPref = flag("lyricsPreview", true)
    val accentPref = choice("accent", AccentChoice.Art, AccentChoice.entries) { it.id }
    val visualStylePref = choice("visualStyle", VisualStyle.Editorial, VisualStyle.entries) { it.id }
    val materialExpressivePref = flag("materialExpressive", false)
    val dynamicColorPref = flag("dynamicColor", true)
    val sectionStylesPref = styleMap("sectionStyles")
    val homeSectionsPref = Pref(
        core, "homeSections", HomeSection.entries,
        parse = { raw ->
            raw.split(",").flatMap { token ->
                // Backward compatibility: older versions stored "discover" for both SoulSync Home shelves.
                if (token == "discover") listOf(HomeSection.Made, HomeSection.Releases)
                else listOfNotNull(HomeSection.entries.firstOrNull { it.id == token })
            }.distinct()
        },
        format = { list -> list.joinToString(",") { it.id } },
    )
    val albumSortPref = choice("albumSort", AlbumSort.Name, AlbumSort.entries) { it.id }
    val compactPref = flag("compact", false)
    val tapPlaysOnlySongPref = Pref(
        core, "tapPlaysOnlySong", SongActivateAction.List,
        parse = { raw ->
            when (raw) {
                "true", "1", "song" -> SongActivateAction.Song
                "radio" -> SongActivateAction.Radio
                else -> SongActivateAction.List
            }
        },
        format = { it.id },
    )
    val sidebarCompactPref = flag("sidebarCompact", false)
    val playlistsExpandedPref = flag("playlistsExpanded", true)
    val sidebarPlaylistOrderPref = Pref(
        core, "sidebarPlaylistOrder", emptyList<String>(),
        parse = { raw -> raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() } },
        format = { ids -> ids.joinToString("\n") },
    )

    var swipeLeft by swipeLeftPref
    var swipeRight by swipeRightPref
    var lyricsPreview by lyricsPreviewPref
    var accent by accentPref
    var visualStyle by visualStylePref
    var materialExpressive by materialExpressivePref
    var dynamicColor by dynamicColorPref
    var sectionStyles by sectionStylesPref
    var homeSections by homeSectionsPref
    var albumSort by albumSortPref
    var compact by compactPref
    var tapPlaysOnlySong by tapPlaysOnlySongPref
    var sidebarCompact by sidebarCompactPref
    var playlistsExpanded by playlistsExpandedPref
    var sidebarPlaylistOrder by sidebarPlaylistOrderPref

    val activePreset: LayoutPreset?
        get() = LayoutPreset.entries.firstOrNull { it.matches(visualStyle, sectionStyles) }

    val featuredStyle: FeaturedStyle
        get() = sectionStyles[HomeSection.Featured.id]?.let { id -> FeaturedStyle.entries.firstOrNull { it.id == id } } ?: FeaturedStyle.Banner

    fun shelfStyle(section: HomeSection): ShelfStyle =
        sectionStyles[section.id]?.let { id -> ShelfStyle.entries.firstOrNull { it.id == id } } ?: ShelfStyle.Tiles

    fun libraryLayout(section: LibrarySection): LibraryLayout =
        sectionStyles[section.name.lowercase()]?.let { id -> LibraryLayout.entries.firstOrNull { it.id == id } } ?: LibraryLayout.Grid

    fun setFeaturedStyle(style: FeaturedStyle) {
        updateSectionStyle(HomeSection.Featured.id, if (style == FeaturedStyle.Banner) null else style.id)
    }

    fun setShelfStyle(section: HomeSection, style: ShelfStyle) {
        updateSectionStyle(section.id, if (style == ShelfStyle.Tiles) null else style.id)
    }

    fun setLibraryLayout(section: LibrarySection, layout: LibraryLayout) {
        updateSectionStyle(section.name.lowercase(), if (layout == LibraryLayout.Grid) null else layout.id)
    }

    fun apply(preset: LayoutPreset) {
        visualStyle = preset.visualStyle
        sectionStyles = preset.stylesMap()
    }

    private fun updateSectionStyle(key: String, value: String?) {
        val next = sectionStyles.toMutableMap()
        if (value == null) next.remove(key) else next[key] = value
        sectionStyles = next
    }
}

/** The prefs read by theme-level helpers that have no [AppState] at hand. */
internal var activePrefs by mutableStateOf<Prefs?>(null)
