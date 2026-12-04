package dev.filippo.groove.cast

import dev.filippo.groove.player.EngineItem
import dev.filippo.groove.player.EngineListener
import dev.filippo.groove.player.EngineState
import dev.filippo.groove.player.RepeatMode
import dev.filippo.groove.provider.CanonicalId
import dev.filippo.groove.provider.ProviderType
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Instant

/** [url] is the public address; [localUrl] is used instead on the home Wi-Fi when it answers. */
data class HomeAssistantSettings(val url: String, val token: String, val localUrl: String = "") {
    val configured: Boolean get() = url.isNotBlank() && token.isNotBlank()
}

internal val haJson = Json { ignoreUnknownKeys = true }

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

internal fun haBase(url: String) = url.trim().trimEnd('/').let { if ("://" in it) it else "https://$it" }

/** How long a receiver takes to settle on a new input before Music Assistant can play there. */
internal var INPUT_SWITCH_MS = 2_000L

/** A Home Assistant media player for the speaker itself, e.g. its Yamaha MusicCast entity. */
data class SpeakerControl(val id: String, val source: String?, val sources: List<String>, val muted: Boolean = false)

/** Home Assistant's REST API: the way to Music Assistant players, at home and away. */
class HomeAssistantApi(private val http: HttpClient, token: String, private val baseUrl: () -> String) {
    constructor(http: HttpClient, settings: HomeAssistantSettings) : this(http, settings.token, { settings.url })

    private val token = token.trim()
    private val base: String get() = haBase(baseUrl())

    private suspend fun check(response: HttpResponse): String {
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val message = runCatching { haJson.parseToJsonElement(text).jsonObject.str("message") }.getOrNull()
            throw IllegalStateException("Home Assistant: ${message ?: text.take(200).ifBlank { response.status.toString() }}")
        }
        return text
    }

    private suspend fun get(path: String): JsonElement =
        haJson.parseToJsonElement(check(http.get("$base$path") { header("Authorization", "Bearer $token") }))

    /** Runs an action; returns its response when [response] is set. */
    suspend fun action(domain: String, name: String, entity: String, response: Boolean = false, data: JsonObjectBuilder.() -> Unit = {}): JsonElement {
        val body = buildJsonObject { put("entity_id", entity); data() }
        val text = check(http.post("$base/api/services/$domain/$name${if (response) "?return_response" else ""}") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        })
        return haJson.parseToJsonElement(text)
    }

    suspend fun version(): String = "Home Assistant ${(get("/api/config") as? JsonObject)?.str("version").orEmpty()}".trim()

    /** Music Assistant speakers, as Home Assistant media players. */
    suspend fun players(): List<CastTarget> = get("/api/states").jsonArray.mapNotNull { e ->
        val o = e.jsonObject
        val id = o.str("entity_id")?.takeIf { it.startsWith("media_player.") } ?: return@mapNotNull null
        val attrs = o["attributes"] as? JsonObject ?: return@mapNotNull null
        if (!attrs.containsKey("mass_player_type") || o.str("state") == "unavailable") return@mapNotNull null
        CastTarget(id, attrs.str("friendly_name") ?: id, CastTarget.KIND_HOME_ASSISTANT, "Music Assistant")
    }

    suspend fun state(entity: String): JsonObject = get("/api/states/$entity").jsonObject

    /** The speaker's own media players (same device name and model as Music Assistant's [entity]), with their inputs. */
    suspend fun speakerControls(entity: String): List<SpeakerControl> {
        val template = "{% set e = '$entity' %}{% set d = device_id(e) %}{% set ns = namespace(out=[]) %}{% if d %}" +
            "{% for s in states.media_player if s.entity_id != e and s.state not in ['off', 'unavailable'] and s.attributes.mass_player_type is not defined %}" +
            "{% set d2 = device_id(s.entity_id) %}{% if d2 and device_attr(d2, 'name') == device_attr(d, 'name') and device_attr(d2, 'model') == device_attr(d, 'model') %}" +
            "{% set ns.out = ns.out + [{'id': s.entity_id, 'source': s.attributes.source, 'sources': s.attributes.source_list or [], 'muted': s.attributes.is_volume_muted or false}] %}" +
            "{% endif %}{% endfor %}{% endif %}{{ ns.out | tojson }}"
        val text = check(http.post("$base/api/template") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("template", template) }.toString())
        })
        return haJson.parseToJsonElement(text).jsonArray.map { e ->
            val o = e.jsonObject
            SpeakerControl(o.str("id").orEmpty(), o.str("source"), (o["sources"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(), o.bool("muted") == true)
        }
    }

    /** Moves the speaker behind Music Assistant's [entity] to its AirPlay input, which also ends a DLNA stream; returns the controls it switched. */
    suspend fun moveSpeakerToAirPlay(entity: String): List<SpeakerControl> = runCatching {
        speakerControls(entity).filter { control ->
            val airPlay = control.sources.firstOrNull { it.equals("AirPlay", ignoreCase = true) } ?: return@filter false
            if (control.source == airPlay) return@filter false
            action("media_player", "select_source", control.id) { put("source", airPlay) }
            println("GrooveCast moved ${control.id} from ${control.source} to $airPlay")
            true
        }
    }.onFailure { println("GrooveCast couldn't switch the speaker's input: ${it.message}") }.getOrDefault(emptyList())

    /** Music Assistant's queue for [entity]: current_index, elapsed_time, current_item… */
    suspend fun queue(entity: String): JsonObject? =
        (action("music_assistant", "get_queue", entity, response = true) as? JsonObject)
            ?.get("service_response")?.let { it as? JsonObject }?.get(entity) as? JsonObject
}

internal fun musicAssistantScheme(type: ProviderType): String? = when (type) {
    ProviderType.OPENSUBSONIC -> "opensubsonic"
    ProviderType.JELLYFIN, ProviderType.EMBY -> "jellyfin"
    ProviderType.PLEX -> "plex"
    ProviderType.LOCAL, ProviderType.WEBDAV, ProviderType.LMS -> null
}

/** Maps a canonical or bare song ID to a Music Assistant track URI using the originating provider type. */
internal fun musicAssistantTrackUri(
    itemId: String,
    providerTypeForServer: (String) -> ProviderType?,
    defaultScheme: String = "opensubsonic",
): String {
    val parsed = CanonicalId.parse(itemId)
    if (parsed != null) {
        val scheme = providerTypeForServer(parsed.serverId)?.let(::musicAssistantScheme) ?: defaultScheme
        return "$scheme://track/${parsed.remoteId}"
    }
    return "$defaultScheme://track/$itemId"
}

/**
 * Plays through a Music Assistant player reached via Home Assistant. HA can only replace or extend the speaker's
 * queue, so the speaker holds the queue from the current song on ([offset] is where it starts in ours).
 */
internal class HomeAssistantEngine(
    private val api: HomeAssistantApi,
    override val target: CastTarget,
    private val provider: String,
    private val scope: CoroutineScope,
    /** Move the speaker to its AirPlay input first: one still busy with a DLNA stream ignores Music Assistant. */
    private var takeSpeaker: Boolean = false,
    private val trackUri: ((EngineItem) -> String)? = null,
    private val onError: (String) -> Unit,
) : CastEngine {
    private val entity = target.id
    private var listener: EngineListener? = null
    private var items: List<EngineItem> = emptyList()
    /** Index in [items] of the speaker queue's first song; null until known (after [adopt]). */
    private var offset: Int? = 0
    private var state = EngineState()
    private var pending: Pair<Int, Long>? = null
    private var quietUntil = 0L
    private val commands = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val worker: Job
    private val poller: Job

    init {
        worker = scope.launch {
            for (command in commands) runCatching { command() }.onFailure { onError(it.message ?: "Home Assistant didn't respond") }
        }
        poller = scope.launch {
            send { api.action("media_player", "shuffle_set", entity) { put("shuffle", false) } }
            while (true) {
                delay(1_000)
                if (now() >= quietUntil) runCatching { refresh() }
            }
        }
    }

    private fun send(block: suspend () -> Unit) {
        quietUntil = now() + 2_500
        commands.trySend(block)
    }

    private var reportedAt = 0L

    private fun report(update: EngineState) {
        state = update
        reportedAt = now()
        listener?.onStateChanged(update)
    }

    private fun uri(item: EngineItem) = trackUri?.invoke(item) ?: musicAssistantTrackUri(item.id, { null }, provider)

    /** Replaces the speaker's queue with [tail] (ours from [index] on) and starts it. */
    private suspend fun setSpeakerMuted(controls: List<SpeakerControl>, muted: Boolean) = controls.filter { !it.muted }.forEach { control ->
        runCatching { api.action("media_player", "volume_mute", control.id) { put("is_volume_muted", muted) } }
            .onFailure { println("GrooveCast couldn't ${if (muted) "mute" else "unmute"} ${control.id}: ${it.message}") }
    }

    private suspend fun start(index: Int, positionMs: Long, tail: List<EngineItem>) {
        offset = index
        val switched = if (takeSpeaker) api.moveSpeakerToAirPlay(entity) else emptyList()
        takeSpeaker = false
        val playMedia: suspend () -> Unit = {
            api.action("music_assistant", "play_media", entity) {
                put("media_id", JsonArray(tail.map { JsonPrimitive(uri(it)) }))
                put("media_type", "track")
                put("enqueue", "replace")
            }
        }
        if (switched.isNotEmpty()) delay(INPUT_SWITCH_MS)
        if (positionMs <= 2_000) return playMedia()
        quietUntil = Long.MAX_VALUE
        try {
            // A receiver just moved to AirPlay plays 0:00 first; its own mute, unlike Music Assistant's, outlasts the new stream.
            setSpeakerMuted(switched, true)
            if (startLoadedThenSeek(tail, positionMs)) {
                println("GrooveCast started mid-track at ${positionMs}ms by loading then seeking")
            } else {
                startMuted(positionMs, playMedia)
            }
            // AirPlay plays a couple of seconds behind, so 0:00 can still be on its way.
            if (switched.isNotEmpty()) delay(INPUT_SWITCH_MS)
        } finally {
            withContext(NonCancellable) { setSpeakerMuted(switched, false) }
            // Shows where the speaker really is now, instead of counting from when it was asked to start.
            quietUntil = 0
            runCatching { refresh() }
            quietUntil = now() + 2_500
        }
    }

    /** MA's seek restarts the stream at the position, so a loaded but stopped queue starts right there. */
    private suspend fun startLoadedThenSeek(tail: List<EngineItem>, positionMs: Long): Boolean = runCatching {
        api.action("media_player", "clear_playlist", entity)
        api.action("music_assistant", "play_media", entity) {
            put("media_id", JsonArray(tail.map { JsonPrimitive(uri(it)) }))
            put("media_type", "track")
            put("enqueue", "add")
        }
        api.action("media_player", "media_seek", entity) { put("seek_position", positionMs / 1000) }
        withTimeoutOrNull(4_000) {
            while (api.state(entity).str("state") != "playing" || !reached(positionMs)) delay(250)
        } != null
    }.onFailure { println("GrooveCast load-then-seek failed: ${it.message}") }.getOrDefault(false)

    private suspend fun reached(positionMs: Long) = ((api.queue(entity)?.num("elapsed_time") ?: 0.0) * 1000) >= positionMs - 1_500

    private suspend fun awaitPosition(positionMs: Long) {
        for (attempt in 0 until 12) {
            if (reached(positionMs)) return
            delay(250)
        }
    }

    /** Fallback: start from 0:00 muted, seek, then unmute. */
    private suspend fun startMuted(positionMs: Long, playMedia: suspend () -> Unit) {
        val attrs = api.state(entity)["attributes"] as? JsonObject
        val canMute = ((attrs?.num("supported_features")?.toLong() ?: 0) and 8L) != 0L && attrs?.bool("is_volume_muted") != true
        val mute: suspend () -> Unit = { api.action("media_player", "volume_mute", entity) { put("is_volume_muted", true) } }
        fun JsonObject.muted() = (this["attributes"] as? JsonObject)?.bool("is_volume_muted") == true
        var remuted = false
        try {
            if (canMute) {
                mute()
                withTimeoutOrNull(1_500) { while (!api.state(entity).muted()) delay(150) }
            }
            playMedia()
            for (attempt in 0 until 20) {
                delay(250)
                val s = api.state(entity)
                if (s.str("state") == "playing") {
                    // Some speakers drop the mute when a new stream starts.
                    if (canMute && !s.muted()) { mute(); remuted = true }
                    api.action("media_player", "media_seek", entity) { put("seek_position", positionMs / 1000) }
                    break
                }
            }
            awaitPosition(positionMs)
        } finally {
            if (canMute) withContext(NonCancellable) { runCatching { api.action("media_player", "volume_mute", entity) { put("is_volume_muted", false) } } }
        }
        println("GrooveCast started mid-track at ${positionMs}ms muted (muted=$canMute, remuted=$remuted)")
    }

    private suspend fun refresh() {
        val s = api.state(entity)
        val attrs = s["attributes"] as? JsonObject
        if (polls++ % 3 == 0) speakerVolume.reported(attrs?.num("volume_level")?.let { (it * 100).toInt() })
        val q = api.queue(entity) ?: return
        val current = (q["current_index"] as? JsonPrimitive)?.intOrNull ?: return
        val playing = s.str("state") == "playing"
        val base = offset ?: (state.index - current).also { offset = it }
        val index = (base + current).coerceIn(0, items.lastIndex.coerceAtLeast(0))
        // Music Assistant's queue has the current time; HA's media_position can lag behind it (e.g. after a seek).
        val reported = q.num("elapsed_time")?.let { (it * 1000).toLong() } ?: attrs?.num("media_position")?.let { p ->
            val updated = attrs.str("media_position_updated_at")?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }
            (p * 1000).toLong() + if (playing && updated != null) (now() - updated).coerceAtLeast(0) else 0
        } ?: 0
        // elapsed_time has whole seconds: keep the running position unless it's clearly off.
        val running = state.positionMs + if (state.playing && !state.buffering) now() - reportedAt else 0
        val position = if (playing && index == state.index && kotlin.math.abs(reported - running) < 1_500) running else reported
        if (polls % 10 == 1) println("GrooveCast HA position: queue ${q.num("elapsed_time")}s, HA ${attrs?.num("media_position")}s, shown ${position}ms")
        val duration = attrs?.num("media_duration")?.let { (it * 1000).toLong() }?.takeIf { it > 0 } ?: items.getOrNull(index)?.durationMs ?: 0
        if (now() < quietUntil) return
        report(EngineState(index, position, duration, playing, buffering = false))
    }

    override fun setListener(listener: EngineListener) {
        this.listener = listener
    }

    override fun setQueue(items: List<EngineItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) {
        this.items = items
        pending = if (playWhenReady) null else startIndex to startPositionMs
        report(EngineState(startIndex, startPositionMs, items[startIndex].durationMs, playWhenReady, buffering = playWhenReady))
        val tail = items.drop(startIndex)
        if (playWhenReady) send { start(startIndex, startPositionMs, tail) }
        else send { api.action("media_player", "media_pause", entity) }
    }

    override fun adopt(items: List<EngineItem>, index: Int, playing: Boolean) {
        this.items = items
        offset = null
        pending = null
        report(EngineState(index, 0, items[index].durationMs, playing))
    }

    override fun play() {
        val start = pending
        pending = null
        report(state.copy(playing = true))
        val tail = start?.let { items.drop(it.first) }.orEmpty()
        send {
            if (start != null) start(start.first, start.second, tail)
            else api.action("media_player", "media_play", entity)
        }
    }

    override fun pause() {
        report(state.copy(playing = false))
        send { api.action("media_player", "media_pause", entity) }
    }

    override fun seekTo(positionMs: Long) {
        report(state.copy(positionMs = positionMs))
        pending?.let { pending = it.first to positionMs; return }
        send { api.action("media_player", "media_seek", entity) { put("seek_position", positionMs / 1000) } }
    }

    override fun skipTo(index: Int) {
        if (index !in items.indices) return
        pending = null
        val from = state.index
        report(EngineState(index, 0, items[index].durationMs, playing = true, buffering = true))
        val tail = items.drop(index)
        send {
            if (index == from + 1 && offset != null) api.action("media_player", "media_next_track", entity)
            else start(index, 0, tail)
        }
    }

    override fun addItems(items: List<EngineItem>) {
        this.items += items
        if (pending != null) return
        send {
            api.action("music_assistant", "play_media", entity) {
                put("media_id", JsonArray(items.map { JsonPrimitive(uri(it)) }))
                put("media_type", "track")
                put("enqueue", "add")
            }
        }
    }

    override fun replaceQueue(items: List<EngineItem>, index: Int) {
        val samePrefix = this.items.size > index && this.items.take(index + 1).map { it.id } == items.take(index + 1).map { it.id }
        val position = state.positionMs
        val playing = state.playing
        this.items = items
        report(state.copy(index = index))
        if (pending != null) { pending = index to position; return }
        val upcoming = items.drop(index + 1)
        val tail = items.drop(index)
        send {
            if (samePrefix && offset != null) {
                if (upcoming.isNotEmpty()) api.action("music_assistant", "play_media", entity) {
                    put("media_id", JsonArray(upcoming.map { JsonPrimitive(uri(it)) }))
                    put("media_type", "track")
                    put("enqueue", "replace_next")
                }
            } else {
                start(index, position, tail)
                if (!playing) api.action("media_player", "media_pause", entity)
            }
        }
    }

    override fun setRepeat(mode: Int) {
        val value = when (mode) { RepeatMode.ONE -> "one"; RepeatMode.ALL -> "all"; else -> "off" }
        send { api.action("media_player", "repeat_set", entity) { put("repeat", value) } }
    }

    private val speakerVolume = SpeakerVolume(scope) { percent ->
        api.action("media_player", "volume_set", entity) { put("volume_level", percent / 100.0) }
    }
    override val volume = speakerVolume.value
    private var polls = 0

    override fun setVolume(percent: Int) = speakerVolume.set(percent)

    override suspend fun stop(): Long? {
        val stoppedAt = CompletableDeferred<Long?>()
        send {
            try {
                api.action("media_player", "media_pause", entity)
                delay(400)
                val q = api.queue(entity)
                val attrs = api.state(entity)["attributes"] as? JsonObject
                println("GrooveCast paused: queue ${q?.filterKeys { "elapsed" in it || "updated" in it }}, HA ${attrs?.num("media_position")}s at ${attrs?.str("media_position_updated_at")}, now ${Clock.System.now()}")
                stoppedAt.complete(q?.num("elapsed_time")?.let { (it * 1000).toLong() })
            } finally {
                stoppedAt.complete(null)
            }
        }
        return withTimeoutOrNull(3_000) { stoppedAt.await() }
    }

    override fun release() {
        speakerVolume.close()
        poller.cancel()
        commands.close()
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()
}
