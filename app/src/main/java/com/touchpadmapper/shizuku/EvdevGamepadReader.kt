package com.touchpadmapper.shizuku

import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class InputDeviceKind(val label: String) {
    GAMEPAD("手柄"),
    KEYBOARD("键盘"),
    MOUSE("鼠标")
}

data class AxisCalibration(
    val min: Int,
    val max: Int,
    val flat: Int
) {
    fun normalizeSigned(value: Int): Float {
        val span = (max - min).toFloat()
        if (span <= 0f) return 0f
        val center = (min + max) / 2f
        val halfSpan = span / 2f
        val raw = (value - center) / halfSpan
        return raw.coerceIn(-1f, 1f)
    }

    fun normalizeUnsigned(value: Int): Float {
        val span = (max - min).toFloat()
        if (span <= 0f) return 0f
        return ((value - min) / span).coerceIn(0f, 1f)
    }
}

data class InputDeviceInfo(
    val path: String,
    val name: String,
    val kinds: Set<InputDeviceKind>,
    val axes: Map<Int, AxisCalibration>,
    /** True if device exposes ABS_RX/ABS_RY (USB XInput); false if right stick is on ABS_Z/ABS_RZ (Xiaomi BT / Android HID). */
    val hasRxRy: Boolean
)

interface RawInputEventListener {
    fun onDeviceAttached(device: InputDeviceInfo)
    fun onKeyEvent(evdevCode: Int, pressed: Boolean)
    fun onAxisEvent(device: InputDeviceInfo, axisCode: Int, value: Int, calibration: AxisCalibration?)
    fun onRelativeEvent(relCode: Int, delta: Int)
}

class EvdevGamepadReader(
    private val listener: RawInputEventListener
) {
    private val running = AtomicBoolean(false)
    private val activePaths = ConcurrentHashMap<String, FileInputStream>()
    private val workerThreads = mutableListOf<Thread>()
    private var hotplugWatcher: ScheduledExecutorService? = null

    fun discoverInputDevices(): List<InputDeviceInfo> {
        val result = mutableListOf<InputDeviceInfo>()
        val inputDir = File("/dev/input")
        val eventFiles = inputDir.listFiles { f -> f.name.startsWith("event") }
            ?.sortedBy { it.name.removePrefix("event").toIntOrNull() ?: Int.MAX_VALUE }
            ?: return result

        for (file in eventFiles) {
            val info = probeDevice(file.absolutePath)
            if (info != null) {
                result.add(info)
            }
        }
        return result
    }

    private fun probeDevice(path: String): InputDeviceInfo? {
        return try {
            val proc = ProcessBuilder("getevent", "-p", path)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            proc.waitFor()

            val nameMatch = Regex("name:\\s+\"([^\"]+)\"").find(output)
            val name = nameMatch?.groupValues?.get(1) ?: path

            val isTouchscreen = output.contains("0035") && output.contains("0036")
            if (isTouchscreen) return null

            val kinds = mutableSetOf<InputDeviceKind>()

            if (output.contains("0130") || output.contains("0131") ||
                output.contains("0133") || output.contains("0134")
            ) {
                kinds.add(InputDeviceKind.GAMEPAD)
            }

            if (output.contains("REL (0002)") && output.contains("0110")) {
                kinds.add(InputDeviceKind.MOUSE)
            }

            if (output.contains("0011") && output.contains("001e") &&
                output.contains("001f") && output.contains("0020")
            ) {
                kinds.add(InputDeviceKind.KEYBOARD)
            }

            if (kinds.isEmpty()) return null

            val axes = mutableMapOf<Int, AxisCalibration>()
            val absRegex = Regex(
                "([0-9a-fA-F]{4})\\s*:\\s*value\\s+-?\\d+,\\s*min\\s+(-?\\d+),\\s*max\\s+(-?\\d+),\\s*fuzz\\s+\\d+,\\s*flat\\s+(\\d+)"
            )
            for (match in absRegex.findAll(output)) {
                val code = match.groupValues[1].toInt(16)
                val min = match.groupValues[2].toInt()
                val max = match.groupValues[3].toInt()
                val flat = match.groupValues[4].toInt()
                axes[code] = AxisCalibration(min, max, flat)
            }

            val hasRxRy = axes.containsKey(ABS_RX) || axes.containsKey(ABS_RY)
            InputDeviceInfo(path = path, name = name, kinds = kinds, axes = axes, hasRxRy = hasRxRy)
        } catch (t: Throwable) {
            Log.d(TAG, "probeDevice($path) skipped: ${t.message}")
            null
        }
    }

    fun start(): Boolean {
        if (running.getAndSet(true)) return true
        attachNewDevices()
        hotplugWatcher = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "EvdevHotplugWatcher").apply { isDaemon = true }
        }.also { exec ->
            exec.scheduleWithFixedDelay({
                if (running.get()) {
                    try {
                        attachNewDevices()
                    } catch (_: Throwable) {
                    }
                }
            }, 2500L, 2500L, TimeUnit.MILLISECONDS)
        }
        return true
    }

    private fun attachNewDevices() {
        val is64Bit = is64BitProcess()
        val eventSize = if (is64Bit) 24 else 16
        val typeOffset = if (is64Bit) 16 else 8

        val devices = discoverInputDevices()
        for (device in devices) {
            if (activePaths.containsKey(device.path)) continue
            listener.onDeviceAttached(device)
            val thread = Thread({
                readLoop(device, eventSize, typeOffset)
            }, "EvdevReader-${File(device.path).name}")
            thread.isDaemon = true
            synchronized(workerThreads) { workerThreads.add(thread) }
            thread.start()
        }
    }

    private fun readLoop(device: InputDeviceInfo, eventSize: Int, typeOffset: Int) {
        val buf = ByteArray(eventSize * 16)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        try {
            val fis = FileInputStream(device.path)
            activePaths[device.path] = fis
            fis.use { stream ->
                while (running.get()) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    var offset = 0
                    while (offset + eventSize <= n) {
                        val type = bb.getShort(offset + typeOffset).toInt() and 0xFFFF
                        val code = bb.getShort(offset + typeOffset + 2).toInt() and 0xFFFF
                        val value = bb.getInt(offset + typeOffset + 4)

                        when (type) {
                            EV_KEY -> {
                                if (value == 0 || value == 1) {
                                    listener.onKeyEvent(code, value == 1)
                                }
                            }
                            EV_REL -> {
                                if (value != 0) {
                                    listener.onRelativeEvent(code, value)
                                }
                            }
                            EV_ABS -> {
                                listener.onAxisEvent(device, code, value, device.axes[code])
                            }
                        }
                        offset += eventSize
                    }
                }
            }
        } catch (t: Throwable) {
            if (running.get()) {
                Log.w(TAG, "Reader loop ended for ${device.name}: ${t.message}")
            }
        } finally {
            activePaths.remove(device.path)
        }
    }

    fun stop() {
        running.set(false)
        hotplugWatcher?.shutdownNow()
        hotplugWatcher = null
        activePaths.values.forEach {
            try { it.close() } catch (_: Throwable) {}
        }
        activePaths.clear()
        synchronized(workerThreads) {
            workerThreads.forEach { it.interrupt() }
            workerThreads.clear()
        }
    }

    private fun is64BitProcess(): Boolean {
        val arch = System.getProperty("os.arch")?.lowercase() ?: ""
        return arch.contains("64")
    }

    companion object {
        private const val TAG = "EvdevGamepadReader"
        const val EV_KEY = 0x01
        const val EV_REL = 0x02
        const val EV_ABS = 0x03

        const val REL_X = 0x00
        const val REL_Y = 0x01

        const val ABS_X = 0x00
        const val ABS_Y = 0x01
        const val ABS_Z = 0x02
        const val ABS_RX = 0x03
        const val ABS_RY = 0x04
        const val ABS_RZ = 0x05
        const val ABS_GAS = 0x09
        const val ABS_BRAKE = 0x0A
        const val ABS_HAT0X = 0x10
        const val ABS_HAT0Y = 0x11
    }
}
