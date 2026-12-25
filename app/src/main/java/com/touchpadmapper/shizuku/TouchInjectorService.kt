package com.touchpadmapper.shizuku

import android.util.Log
import androidx.annotation.Keep
import com.google.gson.Gson
import com.touchpadmapper.model.MappingProfile
import kotlin.system.exitProcess

/**
 * Runs inside the privileged Shizuku UserService process (shell UID 2000).
 * Reads raw gamepad events via evdev and injects concurrent multi-touch MotionEvents.
 */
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

    override fun startCapture(configJson: String, screenWidth: Int, screenHeight: Int): Boolean {
        val profile = parseProfile(configJson) ?: return false
        stopCapture()
        mappingEngine.configure(profile, screenWidth, screenHeight)
        mappingEngine.startLoop()
        val ok = evdevReader.start()
        capturing = ok
        if (!ok) {
            mappingEngine.stopLoop()
        }
        Log.i(TAG, "startCapture($screenWidth x $screenHeight) -> $ok")
        return ok
    }

    override fun updateConfig(configJson: String, screenWidth: Int, screenHeight: Int) {
        val profile = parseProfile(configJson) ?: return
        mappingEngine.configure(profile, screenWidth, screenHeight)
    }

    override fun stopCapture() {
        capturing = false
        evdevReader.stop()
        mappingEngine.stopLoop()
    }

    override fun isCapturing(): Boolean = capturing

    override fun listGamepadDevices(): String {
        val devices = evdevReader.discoverGamepads()
        if (devices.isEmpty()) return "未检测到已连接的物理手柄"
        return devices.joinToString("\n") { "${it.name} (${it.path})" }
    }

    override fun injectTestTap(x: Float, y: Float) {
        touchEngine.pointerDown("test_tap", x, y)
        Thread.sleep(60)
        touchEngine.pointerUp("test_tap")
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
