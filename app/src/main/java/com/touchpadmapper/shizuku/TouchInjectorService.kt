package com.touchpadmapper.shizuku

import android.util.Log
import androidx.annotation.Keep
import com.google.gson.Gson
import com.touchpadmapper.model.MappingProfile
import kotlin.system.exitProcess

@Keep
class TouchInjectorService : ITouchInjector.Stub() {

    private val gson = Gson()
    private val touchEngine = MultiTouchEngine()
    private val mappingEngine = MappingEngine(touchEngine)
    private val evdevReader = EvdevGamepadReader(mappingEngine)

    @Volatile
    private var capturing = false

    override fun destroy() {
        stopCapture()
        exitProcess(0)
    }

    override fun startCapture(
        configJson: String,
        screenWidth: Int,
        screenHeight: Int,
        displayId: Int
    ): Boolean {
        val profile = parseProfile(configJson) ?: return false
        stopCapture()
        touchEngine.setDisplayId(displayId)
        mappingEngine.configure(profile, screenWidth, screenHeight)
        mappingEngine.configureViewport(0, 0, screenWidth, screenHeight)
        mappingEngine.startLoop()
        val ok = evdevReader.start()
        capturing = ok
        if (!ok) {
            mappingEngine.stopLoop()
        }
        Log.i(TAG, "startCapture($screenWidth x $screenHeight, displayId=$displayId) -> $ok")
        return ok
    }

    override fun updateConfig(
        configJson: String,
        screenWidth: Int,
        screenHeight: Int,
        displayId: Int
    ) {
        val profile = parseProfile(configJson) ?: return
        touchEngine.setDisplayId(displayId)
        mappingEngine.configure(profile, screenWidth, screenHeight)
    }

    override fun updateViewport(
        offsetX: Int,
        offsetY: Int,
        viewportWidth: Int,
        viewportHeight: Int
    ) {
        mappingEngine.configureViewport(offsetX, offsetY, viewportWidth, viewportHeight)
    }

    override fun getLastInputDebugInfo(): String = mappingEngine.getLastInputDebugInfo()

    override fun stopCapture() {
        capturing = false
        evdevReader.stop()
        mappingEngine.stopLoop()
    }

    override fun isCapturing(): Boolean = capturing

    override fun listInputDevices(): String {
        val devices = evdevReader.discoverInputDevices()
        if (devices.isEmpty()) return "未检测到已连接的手柄、键盘或鼠标（支持热插拔自动识别）"
        return devices.joinToString("\n") { dev ->
            val tags = dev.kinds.joinToString("/") { it.label }
            val axisHint = if (InputDeviceKind.GAMEPAD in dev.kinds) {
                if (dev.hasRxRy) " · XInput轴" else " · HID/蓝牙轴"
            } else ""
            "[$tags] ${dev.name}$axisHint"
        }
    }

    override fun startKeyRecord() {
        mappingEngine.startKeyRecord()
    }

    override fun pollRecordedKey(): Int {
        return mappingEngine.pollRecordedKey()
    }

    override fun isMouseAimLocked(): Boolean = mappingEngine.mouseAimLocked

    override fun setMouseAimLocked(locked: Boolean) {
        mappingEngine.mouseAimLocked = locked
    }

    private fun parseProfile(json: String): MappingProfile? {
        return try {
            gson.fromJson(json, MappingProfile::class.java)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to parse profile JSON: ${t.message}")
            null
        }
    }

    companion object {
        private const val TAG = "TouchInjectorService"
    }
}
