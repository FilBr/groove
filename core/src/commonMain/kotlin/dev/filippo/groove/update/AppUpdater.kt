package dev.filippo.groove.update

import dev.filippo.groove.platform.KeyValueStore
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock

@Serializable
data class UpdateRelease(
    val version: String,
    val tag: String,
    val title: String,
    val notes: String,
    val htmlUrl: String,
    val assetName: String? = null,
    val assetUrl: String? = null,
    val assetSize: Long = 0L,
) {
    val canDownloadInApp: Boolean get() = !assetUrl.isNullOrBlank() && !assetName.isNullOrBlank()
}

sealed class UpdateState {
    data object Idle : UpdateState()
    data object Checking : UpdateState()
    data class UpToDate(val currentVersion: String) : UpdateState()
    data class Available(val update: UpdateRelease, val dismissed: Boolean = false) : UpdateState()
    data class Downloading(val update: UpdateRelease, val progress: Float) : UpdateState()
    data class Ready(val update: UpdateRelease, val filePath: String) : UpdateState()
    data class Failed(val message: String, val update: UpdateRelease? = null) : UpdateState()
}

/** Checks GitHub Releases for newer Groove versions and downloads the matching platform installer. */
class AppUpdater(
    private val http: HttpClient,
    private val store: KeyValueStore,
    private val platform: String,
    private val scope: CoroutineScope,
    private val latestReleaseUrl: String = DEFAULT_LATEST_URL,
    private val clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    /** Silently checks at most once per 24 hours on launch; restores any cached pending update while throttled. */
    fun checkOnLaunch(currentVersion: String, preferAppImage: Boolean = false) {
        val current = parseVersion(currentVersion) ?: return
        val last = store.read(KEY_LAST_CHECK)?.toLongOrNull() ?: 0L
        if (clockMs() - last < CHECK_INTERVAL_MS) {
            restoreCachedUpdate(current)
            return
        }
        checkJob?.cancel()
        checkJob = scope.launch {
            runCatching { checkNow(currentVersion, preferAppImage, manual = false) }
        }
    }

    private fun restoreCachedUpdate(current: List<Int>) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Ready) return
        val raw = store.read(KEY_CACHED_RELEASE) ?: return
        val release = runCatching { json.decodeFromString<UpdateRelease>(raw) }.getOrNull() ?: return
        val remote = parseVersion(release.version)
        if (remote == null || compareVersions(remote, current) <= 0) {
            store.write(KEY_CACHED_RELEASE, null)
            return
        }
        val dismissed = store.read(KEY_DISMISSED) == release.version
        _state.value = UpdateState.Available(release, dismissed = dismissed)
    }

    /** Checks GitHub Releases immediately; when [manual] is true, shows Checking / UpToDate / Failed feedback. */
    fun check(currentVersion: String, preferAppImage: Boolean = false, manual: Boolean = true) {
        checkJob?.cancel()
        checkJob = scope.launch {
            runCatching { checkNow(currentVersion, preferAppImage, manual) }
        }
    }

    suspend fun checkNow(currentVersion: String, preferAppImage: Boolean = false, manual: Boolean = true): UpdateState {
        val current = parseVersion(currentVersion)
        if (current == null) {
            val res = UpdateState.UpToDate(currentVersion)
            if (manual) _state.value = res
            return res
        }
        val activeDownload = _state.value
        if (activeDownload is UpdateState.Downloading || activeDownload is UpdateState.Ready) return activeDownload
        if (manual) _state.value = UpdateState.Checking
        return try {
            val response = http.get(latestReleaseUrl) {
                header(HttpHeaders.Accept, "application/vnd.github+json")
                header(HttpHeaders.UserAgent, "Groove/${current.joinToString(".")}")
            }
            if (response.status != HttpStatusCode.OK) {
                val msg = if (response.status == HttpStatusCode.Forbidden) "GitHub rate limit reached. Try again later."
                else "Couldn't check for updates (HTTP ${response.status.value})."
                val fail = UpdateState.Failed(msg)
                if (manual) _state.value = fail
                return fail
            }
            store.write(KEY_LAST_CHECK, clockMs().toString())
            val obj = json.parseToJsonElement(response.bodyAsText()).jsonObject
            if (obj.bool("draft") == true || obj.bool("prerelease") == true) {
                val res = UpdateState.UpToDate(current.joinToString("."))
                if (manual) _state.value = res
                return res
            }
            val tag = obj.str("tag_name").orEmpty()
            val remote = parseVersion(tag)
            if (remote == null || compareVersions(remote, current) <= 0) {
                store.write(KEY_CACHED_RELEASE, null)
                val res = UpdateState.UpToDate(current.joinToString("."))
                _state.value = if (manual) res else UpdateState.Idle
                return res
            }
            val version = remote.joinToString(".")
            val htmlUrl = obj.str("html_url") ?: DEFAULT_RELEASES_PAGE
            val assets = obj["assets"]?.jsonArray?.mapNotNull { it as? JsonObject }.orEmpty()
            val asset = pickAsset(assets, platform, preferAppImage)
            val release = UpdateRelease(
                version = version,
                tag = tag,
                title = obj.str("name")?.takeIf { it.isNotBlank() } ?: "Groove $version",
                notes = obj.str("body").orEmpty().trim(),
                htmlUrl = htmlUrl,
                assetName = asset?.str("name"),
                assetUrl = asset?.str("browser_download_url"),
                assetSize = asset?.long("size") ?: 0L,
            )
            store.write(KEY_CACHED_RELEASE, json.encodeToString(release))
            val dismissed = !manual && store.read(KEY_DISMISSED) == version
            val res = UpdateState.Available(release, dismissed = dismissed)
            _state.value = res
            res
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val fail = UpdateState.Failed(e.message ?: "Couldn't reach GitHub.")
            if (manual) _state.value = fail
            fail
        }
    }

    /** Hides the update banner for [version] while keeping it accessible in Settings → About. */
    fun dismiss(version: String) {
        store.write(KEY_DISMISSED, version)
        val cur = _state.value
        if (cur is UpdateState.Available && cur.update.version == version) {
            _state.value = cur.copy(dismissed = true)
        }
    }

    /** Streams the release's platform installer into [destDir] and emits [UpdateState.Ready] on completion. */
    fun download(release: UpdateRelease, destDir: String) {
        val url = release.assetUrl ?: return
        val name = release.assetName?.takeIf { it.isNotBlank() && '/' !in it && '\\' !in it && ".." !in it } ?: return
        downloadJob?.cancel()
        downloadJob = scope.launch {
            _state.value = UpdateState.Downloading(release, 0f)
            val dir = Path(destDir)
            val part = Path(dir, "$name.part")
            val target = Path(dir, name)
            try {
                withContext(Dispatchers.IO) {
                    SystemFileSystem.createDirectories(dir)
                    runCatching { SystemFileSystem.delete(part, mustExist = false) }
                    http.prepareGet(url) {
                        header(HttpHeaders.UserAgent, "Groove/${release.version}")
                    }.execute { response ->
                        if (response.status != HttpStatusCode.OK) {
                            throw IllegalStateException("Download failed (HTTP ${response.status.value})")
                        }
                        val total = response.contentLength() ?: release.assetSize.takeIf { it > 0 } ?: -1L
                        val channel = response.bodyAsChannel()
                        val buf = ByteArray(64 * 1024)
                        var written = 0L
                        var lastPct = -1
                        SystemFileSystem.sink(part).buffered().use { sink ->
                            while (true) {
                                val n = channel.readAvailable(buf, 0, buf.size)
                                if (n < 0) break
                                if (n == 0) continue
                                sink.write(buf, 0, n)
                                written += n
                                val progress = if (total > 0) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else -1f
                                val pct = if (progress < 0f) -1 else (progress * 100f).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    _state.value = UpdateState.Downloading(release, progress)
                                }
                            }
                        }
                        if (written == 0L) throw IllegalStateException("Downloaded update was empty")
                    }
                    runCatching { SystemFileSystem.delete(target, mustExist = false) }
                    SystemFileSystem.atomicMove(part, target)
                }
                _state.value = UpdateState.Ready(release, target.toString())
            } catch (e: CancellationException) {
                runCatching { SystemFileSystem.delete(part, mustExist = false) }
                _state.value = UpdateState.Available(release, dismissed = false)
                throw e
            } catch (e: Exception) {
                runCatching { SystemFileSystem.delete(part, mustExist = false) }
                _state.value = UpdateState.Failed(e.message ?: "Download failed.", release)
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        val cur = _state.value
        if (cur is UpdateState.Downloading) {
            _state.value = UpdateState.Available(cur.update, dismissed = false)
        }
    }

    companion object {
        const val DEFAULT_LATEST_URL = "https://api.github.com/repos/FilBr/groove/releases/latest"
        const val DEFAULT_RELEASES_PAGE = "https://github.com/FilBr/groove/releases/latest"
        private const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
        private const val KEY_LAST_CHECK = "update.lastCheckMs"
        private const val KEY_DISMISSED = "update.dismissedVersion"
        private const val KEY_CACHED_RELEASE = "update.cachedRelease"

        /** Parses strings like "v0.3.1", "0.3.1", or "0.3.1 (9)" into numeric segments; null for "dev". */
        fun parseVersion(raw: String): List<Int>? {
            val cleaned = raw.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore(' ')
                .substringBefore('-')
                .substringBefore('+')
            if (cleaned.isEmpty()) return null
            val parts = cleaned.split('.')
            if (parts.size < 2) return null
            val nums = parts.map { it.toIntOrNull() ?: return null }
            return nums
        }

        fun compareVersions(a: List<Int>, b: List<Int>): Int {
            val max = maxOf(a.size, b.size)
            for (i in 0 until max) {
                val av = a.getOrElse(i) { 0 }
                val bv = b.getOrElse(i) { 0 }
                if (av != bv) return av.compareTo(bv)
            }
            return 0
        }

        internal fun pickAsset(assets: List<JsonObject>, platform: String, preferAppImage: Boolean): JsonObject? {
            fun find(predicate: (String) -> Boolean) = assets.firstOrNull { a ->
                val name = a.str("name")?.lowercase().orEmpty()
                name.isNotEmpty() && !a.str("browser_download_url").isNullOrBlank() && predicate(name)
            }
            return when (platform.lowercase()) {
                "macos" -> find { it.endsWith(".dmg") }
                "android" -> find { it.endsWith(".apk") }
                "windows" -> find { it.endsWith("-setup.exe") } ?: find { it.endsWith(".exe") } ?: find { it.endsWith(".msi") }
                "linux" -> if (preferAppImage) {
                    find { it.endsWith(".appimage") } ?: find { it.endsWith(".deb") }
                } else {
                    find { it.endsWith(".deb") } ?: find { it.endsWith(".appimage") }
                }
                else -> null // iOS / iPadOS links to GitHub Releases rather than self-installing.
            }
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
        private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    }
}
