package dev.filippo.groove.continuity

import dev.filippo.groove.subsonic.redact
import dev.filippo.groove.player.PlayerController
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

data class RemoteSession(val state: SessionState, val receivedAt: TimeSource.Monotonic.ValueTimeMark) {
    fun positionNow(): Long {
        val pos = if (state.playing) state.positionMs + receivedAt.elapsedNow().inWholeMilliseconds else state.positionMs
        val duration = (state.queue.getOrNull(state.index)?.duration ?: 0) * 1000L
        return if (duration > 0) pos.coerceAtMost(duration) else pos
    }
}

/** Hub-based Continuity over a WebSocket: instant, but needs the hub server. */
class ContinuityClient(
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val player: PlayerController,
    override val deviceId: String,
    private val deviceName: String,
    private val platform: String,
    private val hubUrl: String,
    private val hubToken: String,
) : Continuity {
    private val _connected = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _devices = MutableStateFlow<List<DeviceInfo>>(emptyList())
    override val devices: StateFlow<List<DeviceInfo>> = _devices.asStateFlow()

    private val _activeDeviceId = MutableStateFlow<String?>(null)
    override val activeDeviceId: StateFlow<String?> = _activeDeviceId.asStateFlow()

    private val _remote = MutableStateFlow<RemoteSession?>(null)
    override val remote: StateFlow<RemoteSession?> = _remote.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    override val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private var outbox = Channel<Message>(Channel.UNLIMITED)
    private val jobs = mutableListOf<Job>()

    override fun start() {
        jobs += scope.launch { connectLoop() }
        jobs += scope.launch { publishLoop() }
    }

    override fun stop() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        _connected.value = false
    }

    override fun transferTo(target: String) = send(Message.Transfer(target))

    override fun command(target: String, command: RemoteCommand) = send(Message.Command(target, command))

    private fun send(message: Message) {
        if (_connected.value) outbox.trySend(message)
    }

    private suspend fun connectLoop() {
        var backoffMs = 1000L
        while (true) {
            try {
                http.webSocket(urlString = hubUrl) {
                    outbox = Channel(Channel.UNLIMITED)
                    send(Frame.Text(encode(Message.Hello(deviceId, deviceName, platform, hubToken))))
                    _connected.value = true
                    _lastError.value = null
                    backoffMs = 1000L
                    publishNow()
                    val writer = launch { for (m in outbox) send(Frame.Text(encode(m))) }
                    try {
                        for (frame in incoming) {
                            val text = (frame as? Frame.Text)?.readText() ?: continue
                            val message = runCatching { protocolJson.decodeFromString<Message>(text) }.getOrNull() ?: continue
                            scope.launch { onMessage(message) }
                        }
                    } finally {
                        writer.cancel()
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _lastError.value = redact(e.message) ?: e::class.simpleName
            }
            _connected.value = false
            _devices.value = emptyList()
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(30_000)
        }
    }

    private fun onMessage(message: Message) {
        when (message) {
            is Message.Devices -> {
                _devices.value = message.devices
                _activeDeviceId.value = message.activeDeviceId
            }
            is Message.Session -> {
                val state = message.state
                _remote.value = state?.takeIf { it.deviceId != deviceId }?.let { RemoteSession(it, TimeSource.Monotonic.markNow()) }
            }
            is Message.Exec -> execute(message.command)
            is Message.Takeover -> {
                _activeDeviceId.value = deviceId
                _remote.value = null
                player.load(message.state.queue, message.state.index, message.state.positionMs, play = true)
            }
            is Message.Release -> {
                player.pause()
                currentState()?.let { send(Message.State(it.copy(playing = false))) }
            }
            is Message.Error -> _lastError.value = message.message
            else -> Unit
        }
    }

    private fun execute(command: RemoteCommand) {
        when (command.action) {
            "play" -> player.play()
            "pause" -> player.pause()
            "toggle" -> player.toggle()
            "next" -> player.next()
            "previous" -> player.previous()
            "seek" -> command.value?.let(player::seekTo)
            "skipTo" -> command.value?.let { player.skipTo(it.toInt()) }
            "load" -> command.queue?.let { player.load(it, command.value?.toInt() ?: 0) }
            "shuffle" -> player.setShuffle(command.value == 1L)
            "repeat" -> command.value?.let { player.setRepeat(it.toInt()) }
            "enqueue" -> command.queue?.let { if (command.value == 1L) player.playNext(it) else player.enqueue(it) }
            "move" -> if (command.value != null && command.to != null) player.move(command.value.toInt(), command.to.toInt())
            "remove" -> command.value?.let { player.remove(it.toInt()) }
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun publishLoop() {
        val ticker = flow { while (true) { delay(5000); emit(Unit) } }
        val changes = player.state.map { it.index to it.playing }.distinctUntilChanged().map { }
        merge(player.userActions, changes, ticker)
            .debounce(300)
            .collect { publishNow() }
    }

    private fun publishNow() {
        val state = currentState() ?: return
        val active = _activeDeviceId.value == deviceId
        if (active || state.playing) send(Message.State(state))
    }

    private fun currentState(): SessionState? {
        val s = player.state.value
        if (s.current == null) return null
        return SessionState(deviceId, s.queue, s.index, s.positionMs, s.playing, s.shuffle, s.repeat)
    }

    private fun encode(m: Message): String = protocolJson.encodeToString(Message.serializer(), m)
}
