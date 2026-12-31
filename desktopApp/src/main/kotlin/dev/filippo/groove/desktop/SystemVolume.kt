package dev.filippo.groove.desktop

import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.Guid.CLSID
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinNT.HRESULT
import com.sun.jna.ptr.FloatByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** OS master output volume controller for Windows (Core Audio COM) and Linux (PipeWire/PulseAudio). */
interface SystemVolume : AutoCloseable {
    fun getPercent(): Int?
    fun setPercent(percent: Int): Boolean
    fun watch(onChange: (Int) -> Unit): AutoCloseable

    override fun close() = Unit

    companion object {
        fun forOs(os: DesktopOs): SystemVolume? = when (os) {
            DesktopOs.WINDOWS -> WindowsSystemVolume()
            DesktopOs.LINUX -> LinuxSystemVolume.create()
            DesktopOs.MACOS -> null
        }
    }
}

/** Controls Windows default render endpoint volume via Core Audio IAudioEndpointVolume COM vtable. */
internal class WindowsSystemVolume : SystemVolume {
    private val comExec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor {
        Thread(it, "groove-win-volume").apply { isDaemon = true }
    }
    @Volatile private var comReady = false

    private fun <T> onCom(block: () -> T): T? = runCatching {
        comExec.submit<T> {
            if (!comReady) {
                Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, Ole32.COINIT_MULTITHREADED)
                comReady = true
            }
            block()
        }.get(2, TimeUnit.SECONDS)
    }.getOrNull()

    override fun getPercent(): Int? = onCom {
        withEndpointVolume { volPtr ->
            val mutedRef = IntByReference()
            val muteHr = invokeCom(volPtr, 15, volPtr, mutedRef)
            if (COMUtils.SUCCEEDED(muteHr) && mutedRef.value != 0) return@withEndpointVolume 0
            val levelRef = FloatByReference()
            val levelHr = invokeCom(volPtr, 9, volPtr, levelRef)
            if (!COMUtils.SUCCEEDED(levelHr)) return@withEndpointVolume null
            (levelRef.value.coerceIn(0f, 1f) * 100f).roundToInt()
        }
    }

    override fun setPercent(percent: Int): Boolean = onCom {
        val clamped = percent.coerceIn(0, 100)
        withEndpointVolume { volPtr ->
            val hr = invokeCom(volPtr, 7, volPtr, clamped / 100f, Pointer.NULL)
            if (!COMUtils.SUCCEEDED(hr)) return@withEndpointVolume false
            invokeCom(volPtr, 14, volPtr, if (clamped == 0) 1 else 0, Pointer.NULL)
            true
        } ?: false
    } ?: false

    override fun watch(onChange: (Int) -> Unit): AutoCloseable {
        var last = getPercent()
        val future = comExec.scheduleWithFixedDelay({
            val cur = runCatching {
                withEndpointVolume { volPtr ->
                    val mutedRef = IntByReference()
                    val muteHr = invokeCom(volPtr, 15, volPtr, mutedRef)
                    if (COMUtils.SUCCEEDED(muteHr) && mutedRef.value != 0) return@withEndpointVolume 0
                    val levelRef = FloatByReference()
                    val levelHr = invokeCom(volPtr, 9, volPtr, levelRef)
                    if (!COMUtils.SUCCEEDED(levelHr)) return@withEndpointVolume null
                    (levelRef.value.coerceIn(0f, 1f) * 100f).roundToInt()
                }
            }.getOrNull()
            if (cur != null && cur != last) {
                last = cur
                onChange(cur)
            }
        }, 1500, 1500, TimeUnit.MILLISECONDS)
        return AutoCloseable { future.cancel(false) }
    }

    override fun close() {
        comExec.shutdownNow()
    }

    private fun <T> withEndpointVolume(block: (Pointer) -> T?): T? {
        val enumRef = PointerByReference()
        val createHr = Ole32.INSTANCE.CoCreateInstance(
            CLSID_MM_DEVICE_ENUMERATOR,
            null,
            WTypes.CLSCTX_ALL,
            IID_IMM_DEVICE_ENUMERATOR,
            enumRef,
        )
        if (!COMUtils.SUCCEEDED(createHr)) return null
        val enumPtr = enumRef.value ?: return null
        try {
            val devRef = PointerByReference()
            // IMMDeviceEnumerator::GetDefaultAudioEndpoint(eRender=0, eConsole=0)
            val devHr = invokeCom(enumPtr, 4, enumPtr, 0, 0, devRef)
            if (!COMUtils.SUCCEEDED(devHr)) return null
            val devPtr = devRef.value ?: return null
            try {
                val volRef = PointerByReference()
                // IMMDevice::Activate(IID_IAudioEndpointVolume, CLSCTX_ALL, null, &vol)
                val actHr = invokeCom(devPtr, 3, devPtr, IID_IAUDIO_ENDPOINT_VOLUME, WTypes.CLSCTX_ALL, Pointer.NULL, volRef)
                if (!COMUtils.SUCCEEDED(actHr)) return null
                val volPtr = volRef.value ?: return null
                try {
                    return block(volPtr)
                } finally {
                    releaseCom(volPtr)
                }
            } finally {
                releaseCom(devPtr)
            }
        } finally {
            releaseCom(enumPtr)
        }
    }

    private fun invokeCom(comPtr: Pointer, vtableIndex: Int, vararg args: Any): HRESULT {
        val vtable = comPtr.getPointer(0)
        val fnPtr = vtable.getPointer(vtableIndex.toLong() * Native.POINTER_SIZE)
        val fn = Function.getFunction(fnPtr, Function.ALT_CONVENTION)
        return HRESULT(fn.invokeInt(args))
    }

    private fun releaseCom(comPtr: Pointer) {
        runCatching {
            val vtable = comPtr.getPointer(0)
            val fnPtr = vtable.getPointer(2L * Native.POINTER_SIZE)
            Function.getFunction(fnPtr, Function.ALT_CONVENTION).invokeInt(arrayOf(comPtr))
        }
    }

    private companion object {
        val CLSID_MM_DEVICE_ENUMERATOR = CLSID("BCDE0395-E52F-467C-8E3D-C4579291692E")
        val IID_IMM_DEVICE_ENUMERATOR = GUID("A95664D2-9614-4F35-A746-DE8DB63617E6")
        val IID_IAUDIO_ENDPOINT_VOLUME = GUID("5CDF2C82-841E-4546-9722-0CF74078229A")
    }
}

/** Controls Linux default audio sink volume via wpctl (PipeWire) or pactl (PulseAudio). */
internal class LinuxSystemVolume private constructor(private val backend: Backend) : SystemVolume {
    internal enum class Backend { WPCTL, PACTL }

    private val exec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor {
        Thread(it, "groove-linux-volume").apply { isDaemon = true }
    }

    override fun getPercent(): Int? = when (backend) {
        Backend.WPCTL -> runCommand("wpctl", "get-volume", "@DEFAULT_AUDIO_SINK@")?.let(::parseWpctlVolume)
        Backend.PACTL -> {
            val muted = runCommand("pactl", "get-sink-mute", "@DEFAULT_SINK@")?.contains("yes", ignoreCase = true) == true
            if (muted) 0 else runCommand("pactl", "get-sink-volume", "@DEFAULT_SINK@")?.let(::parsePactlVolume)
        }
    }

    override fun setPercent(percent: Int): Boolean {
        val clamped = percent.coerceIn(0, 100)
        return when (backend) {
            Backend.WPCTL -> {
                val vol = "%.2f".format(java.util.Locale.US, clamped / 100.0)
                val ok = runCommandOk("wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", vol)
                if (ok) runCommandOk("wpctl", "set-mute", "@DEFAULT_AUDIO_SINK@", if (clamped == 0) "1" else "0")
                ok
            }
            Backend.PACTL -> {
                val ok = runCommandOk("pactl", "set-sink-volume", "@DEFAULT_SINK@", "$clamped%")
                if (ok) runCommandOk("pactl", "set-sink-mute", "@DEFAULT_SINK@", if (clamped == 0) "1" else "0")
                ok
            }
        }
    }

    override fun watch(onChange: (Int) -> Unit): AutoCloseable {
        var last = getPercent()
        val future = exec.scheduleWithFixedDelay({
            val cur = getPercent()
            if (cur != null && cur != last) {
                last = cur
                onChange(cur)
            }
        }, 1500, 1500, TimeUnit.MILLISECONDS)
        return AutoCloseable { future.cancel(false) }
    }

    override fun close() {
        exec.shutdownNow()
    }

    companion object {
        fun create(): LinuxSystemVolume? = when {
            runCommand("wpctl", "get-volume", "@DEFAULT_AUDIO_SINK@")?.let(::parseWpctlVolume) != null ->
                LinuxSystemVolume(Backend.WPCTL)
            runCommand("pactl", "get-sink-volume", "@DEFAULT_SINK@")?.let(::parsePactlVolume) != null ->
                LinuxSystemVolume(Backend.PACTL)
            else -> null
        }

        internal fun parseWpctlVolume(output: String): Int? {
            if ("[MUTED]" in output) return 0
            val m = Regex("""Volume:\s*([0-9]+(?:\.[0-9]+)?)""").find(output) ?: return null
            val raw = m.groupValues[1].toDoubleOrNull() ?: return null
            return (raw.coerceIn(0.0, 1.0) * 100.0).roundToInt()
        }

        internal fun parsePactlVolume(output: String): Int? {
            val m = Regex("""(\d+)%""").find(output) ?: return null
            return m.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
        }

        private fun runCommand(vararg cmd: String): String? = runCatching {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            if (p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0) out else null
        }.getOrNull()

        private fun runCommandOk(vararg cmd: String): Boolean = runCommand(*cmd) != null
    }
}
