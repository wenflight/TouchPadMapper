package com.touchpadmapper.shizuku

import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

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

data class GamepadDeviceInfo(
    val path: String,
    val name: String,
    val axes: Map<Int, AxisCalibration>
)

interface GamepadEventListener {
    fun onKeyEvent(evdevCode: Int, pressed: Boolean)
    fun onAxisEvent(axisCode: Int, value: Int, calibration: AxisCalibration?)
}

/**
 * Reads raw Linux input_event structs directly from /dev/input/event* inside the Shizuku shell process.
 * Shell (UID 2000) belongs to the `input` group on Android, enabling sub-millisecond capture even
 * while a fullscreen game owns window focus.
 */
class EvdevGamepadReader(
    private val listener: GamepadEventListener
) {
    private val running = AtomicBoolean(false)
    private val workerThreads = mutableListOf<Thread>()
    private val openStreams = mutableListOf<FileInputStream>()

    fun discoverGamepads(): List<GamepadDeviceInfo> {
        val result = mutableListOf<GamepadDeviceInfo>()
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

    private fun probeDevice(path: String): GamepadDeviceInfo? {
        return try {
            val proc = ProcessBuilder("getevent", "-p", path)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            proc.waitFor()

            val nameMatch = Regex("name:\\s+\"([^\"]+)\"").find(output)
            val name = nameMatch?.groupValues?.get(1) ?: path

            // Identify gamepads by presence of BTN_SOUTH (0130) or BTN_EAST (0131) or joystick ABS_X/Y + gamepad keywords
            val hasGamepadButtons = output.contains("0130") || output.contains("0131") ||
                output.contains("0133") || output.contains("0134")
            val isTouchscreen = output.contains("0035") && output.contains("0036") // ABS_MT_POSITION_X/Y
            if (!hasGamepadButtons || isTouchscreen) {
                return null
            }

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

            GamepadDeviceInfo(path = path, name = name, axes = axes)
        } catch (t: Throwable) {
            Log.d(TAG, "probeDevice($path) skipped: ${t.message}")
            null
        }
    }

    fun start(): Boolean {
        if (running.getAndSet(true)) return true
        val devices = discoverGamepads()
        if (devices.isEmpty()) {
            Log.w(TAG, "No gamepad devices found under /dev/input")
            running.set(false)
            return false
        }

        val is64Bit = is64BitProcess()
        val eventSize = if (is64Bit) 24 else 16
        val typeOffset = if (is64Bit) 16 else 8

        for (device in devices) {
            val thread = Thread({
                readLoop(device, eventSize, typeOffset)
            }, "EvdevReader-${File(device.path).name}")
            thread.isDaemon = true
            workerThreads.add(thread)
            thread.start()
        }
        return true
    }

    private fun readLoop(device: GamepadDeviceInfo, eventSize: Int, typeOffset: Int) {
        val buf = ByteArray(eventSize * 16)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        try {
            val fis = FileInputStream(device.path)
            synchronized(openStreams) { openStreams.add(fis) }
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
                                // value: 0 = release, 1 = press, 2 = repeat
                                if (value == 0 || value == 1) {
                                    listener.onKeyEvent(code, value == 1)
                                }
                            }
                            EV_ABS -> {
                                listener.onAxisEvent(code, value, device.axes[code])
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
        }
    }

    fun stop() {
        running.set(false)
        synchronized(openStreams) {
            openStreams.forEach {
                try { it.close() } catch (_: Throwable) {}
            }
            openStreams.clear()
        }
        workerThreads.forEach { it.interrupt() }
        workerThreads.clear()
    }

    private fun is64BitProcess(): Boolean {
        val arch = System.getProperty("os.arch")?.lowercase() ?: ""
        return arch.contains("64")
    }

    companion object {
        private const val TAG = "EvdevGamepadReader"
        const val EV_KEY = 0x01
        const val EV_ABS = 0x03

        // Standard Linux ABS codes
        const val ABS_X = 0x00
        const val ABS_Y = 0x01
        const val ABS_Z = 0x02      // Often LT on Xbox or Right-X on some HID pads
        const val ABS_RX = 0x03     // Often Right-X
        const val ABS_RY = 0x04     // Often Right-Y
        const val ABS_RZ = 0x05     // Often RT on Xbox or Right-Y on some HID pads
        const val ABS_GAS = 0x09    // RT on Xbox One S / Series Bluetooth
        const val ABS_BRAKE = 0x0A  // LT on Xbox One S / Series Bluetooth
        const val ABS_HAT0X = 0x10
        const val ABS_HAT0Y = 0x11
    }
}
