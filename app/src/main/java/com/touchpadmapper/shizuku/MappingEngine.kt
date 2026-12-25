package com.touchpadmapper.shizuku

import android.os.SystemClock
import com.touchpadmapper.model.ControllerTuningPreset
import com.touchpadmapper.model.GamepadKey
import com.touchpadmapper.model.InputKeyRegistry
import com.touchpadmapper.model.MappingNode
import com.touchpadmapper.model.MappingProfile
import com.touchpadmapper.model.MappingType
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow

/**
 * 120Hz (8ms) multi-touch mapping engine with:
 * - Smart per-device axis role detection (supports both USB XInput ABS_RX/RY and Xiaomi BT 0..255 ABS_Z/RZ)
 * - Digital trigger mapping (BTN_TL2/BTN_TR2 -> LT/RT for GameSir X5 Lite & Xiaomi BT)
 * - Hardware-specific auto-tuning (GameSir X5 Lite Hall low deadzone + Xiaomi BT anti-jitter EMA smoothing)
 * - Expo response curve for smooth 3D micro-aiming + fast turn speed
 * - Keyboard WASD 8-way wheel (Alt walk / Shift sprint) + Mouse relative 3D camera
 */
class MappingEngine(
    private val touchEngine: MultiTouchEngine
) : RawInputEventListener {

    @Volatile
    private var profile: MappingProfile? = null
    @Volatile
    private var screenW: Int = 2400
    @Volatile
    private var screenH: Int = 1080

    // Auto-detected hardware preset based on attached gamepad name
    @Volatile
    private var autoDetectedPreset: ControllerTuningPreset = ControllerTuningPreset.AUTO

    @Volatile
    private var recordingKey = false
    @Volatile
    private var recordedKeyCode = 0

    // Gamepad analog stick states [-1, 1]
    @Volatile private var leftX = 0f
    @Volatile private var leftY = 0f
    @Volatile private var rightX = 0f
    @Volatile private var rightY = 0f

    // EMA-smoothed right stick state for jitter-free 3D camera panning
    private var smoothRightX = 0f
    private var smoothRightY = 0f

    // Keyboard WASD + modifier states
    @Volatile private var keyW = false
    @Volatile private var keyA = false
    @Volatile private var keyS = false
    @Volatile private var keyD = false
    @Volatile private var keyWalkMod = false
    @Volatile private var keySprintMod = false

    // Mouse camera aim lock state & accumulated deltas
    @Volatile var mouseAimLocked = false
    private val mouseLock = Any()
    private var pendingMouseDx = 0f
    private var pendingMouseDy = 0f
    private var lastMouseMoveMs = 0L

    private var ltPressed = false
    private var rtPressed = false
    private var hatX = 0
    private var hatY = 0

    private var camActive = false
    private var camCurX = 0f
    private var camCurY = 0f

    private var ticker: ScheduledExecutorService? = null

    fun configure(newProfile: MappingProfile, width: Int, height: Int) {
        profile = newProfile
        screenW = width.coerceAtLeast(1)
        screenH = height.coerceAtLeast(1)
    }

    fun startKeyRecord() {
        recordedKeyCode = 0
        recordingKey = true
    }

    fun pollRecordedKey(): Int {
        val code = recordedKeyCode
        if (code != 0) {
            recordedKeyCode = 0
            recordingKey = false
        }
        return code
    }

    fun startLoop() {
        stopLoop()
        ticker = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "StickMouseTicker120Hz").apply { isDaemon = true }
        }.also { exec ->
            // 120Hz (8ms) tick loop matches 250Hz GameSir X5 Lite + high-refresh Android displays
            exec.scheduleAtFixedRate({ tickSticksAndMouse() }, 0L, 8L, TimeUnit.MILLISECONDS)
        }
    }

    fun stopLoop() {
        ticker?.shutdownNow()
        ticker = null
        camActive = false
        smoothRightX = 0f
        smoothRightY = 0f
        mouseAimLocked = false
        touchEngine.releaseAll()
    }

    override fun onDeviceAttached(device: InputDeviceInfo) {
        if (InputDeviceKind.GAMEPAD !in device.kinds) return
        val lower = device.name.lowercase()
        autoDetectedPreset = when {
            lower.contains("gamesir") || lower.contains("x5") -> ControllerTuningPreset.GAMESIR_X5_LITE
            lower.contains("xiaomi") || lower.contains("mi ") || lower.contains("2717") -> ControllerTuningPreset.XIAOMI_BT
            else -> ControllerTuningPreset.AUTO
        }
    }

    override fun onKeyEvent(evdevCode: Int, pressed: Boolean) {
        // Normalize digital triggers (BTN_TL2 312 / BTN_TR2 313) emitted by GameSir X5 Lite & Xiaomi BT
        val normalizedCode = when (evdevCode) {
            InputKeyRegistry.BTN_TL2 -> GamepadKey.LT.evdevCode
            InputKeyRegistry.BTN_TR2 -> GamepadKey.RT.evdevCode
            else -> evdevCode
        }

        if (recordingKey && pressed) {
            recordedKeyCode = normalizedCode
            return
        }

        val toggleCode = profile?.resolvedMouseAimToggleKey() ?: InputKeyRegistry.KEY_GRAVE
        if (normalizedCode == toggleCode && pressed) {
            mouseAimLocked = !mouseAimLocked
            if (!mouseAimLocked) {
                releaseCameraFinger()
            }
            return
        }

        when (normalizedCode) {
            InputKeyRegistry.KEY_W -> keyW = pressed
            InputKeyRegistry.KEY_A -> keyA = pressed
            InputKeyRegistry.KEY_S -> keyS = pressed
            InputKeyRegistry.KEY_D -> keyD = pressed
            InputKeyRegistry.KEY_LEFTALT -> keyWalkMod = pressed
            InputKeyRegistry.KEY_LEFTSHIFT -> keySprintMod = pressed
        }

        handleDigitalCode(normalizedCode, pressed)
    }

    override fun onRelativeEvent(relCode: Int, delta: Int) {
        if (!mouseAimLocked) return
        synchronized(mouseLock) {
            when (relCode) {
                EvdevGamepadReader.REL_X -> pendingMouseDx += delta.toFloat()
                EvdevGamepadReader.REL_Y -> pendingMouseDy += delta.toFloat()
            }
            lastMouseMoveMs = SystemClock.uptimeMillis()
        }
    }

    override fun onAxisEvent(
        device: InputDeviceInfo,
        axisCode: Int,
        value: Int,
        calibration: AxisCalibration?
    ) {
        val cal = calibration ?: AxisCalibration(0, 65535, 256)
        when (axisCode) {
            EvdevGamepadReader.ABS_X -> leftX = cal.normalizeSigned(value)
            EvdevGamepadReader.ABS_Y -> leftY = cal.normalizeSigned(value)

            EvdevGamepadReader.ABS_RX -> rightX = cal.normalizeSigned(value)
            EvdevGamepadReader.ABS_RY -> rightY = cal.normalizeSigned(value)

            // Smart axis role detection:
            // - If device has ABS_RX/ABS_RY (USB XInput like GameSir X5 Lite): ABS_Z/ABS_RZ are LT/RT triggers
            // - If device does NOT have ABS_RX/ABS_RY (Xiaomi BT 0..255 / Android HID): ABS_Z/ABS_RZ are Right Stick!
            EvdevGamepadReader.ABS_Z -> {
                if (!device.hasRxRy) {
                    rightX = cal.normalizeSigned(value)
                } else {
                    handleTrigger(GamepadKey.LT, cal.normalizeUnsigned(value))
                }
            }
            EvdevGamepadReader.ABS_RZ -> {
                if (!device.hasRxRy) {
                    rightY = cal.normalizeSigned(value)
                } else {
                    handleTrigger(GamepadKey.RT, cal.normalizeUnsigned(value))
                }
            }

            EvdevGamepadReader.ABS_BRAKE -> handleTrigger(GamepadKey.LT, cal.normalizeUnsigned(value))
            EvdevGamepadReader.ABS_GAS -> handleTrigger(GamepadKey.RT, cal.normalizeUnsigned(value))

            EvdevGamepadReader.ABS_HAT0X -> {
                val prev = hatX
                hatX = value.coerceIn(-1, 1)
                if (prev != hatX) {
                    if (prev == -1) handleSyntheticKey(GamepadKey.DPAD_LEFT, false)
                    if (prev == 1) handleSyntheticKey(GamepadKey.DPAD_RIGHT, false)
                    if (hatX == -1) handleSyntheticKey(GamepadKey.DPAD_LEFT, true)
                    if (hatX == 1) handleSyntheticKey(GamepadKey.DPAD_RIGHT, true)
                }
            }
            EvdevGamepadReader.ABS_HAT0Y -> {
                val prev = hatY
                hatY = value.coerceIn(-1, 1)
                if (prev != hatY) {
                    if (prev == -1) handleSyntheticKey(GamepadKey.DPAD_UP, false)
                    if (prev == 1) handleSyntheticKey(GamepadKey.DPAD_DOWN, false)
                    if (hatY == -1) handleSyntheticKey(GamepadKey.DPAD_UP, true)
                    if (hatY == 1) handleSyntheticKey(GamepadKey.DPAD_DOWN, true)
                }
            }
        }
    }

    private fun effectiveTuning(): ControllerTuningPreset {
        val selected = profile?.resolvedTuningPreset() ?: ControllerTuningPreset.AUTO
        return if (selected == ControllerTuningPreset.AUTO) autoDetectedPreset else selected
    }

    private fun handleTrigger(key: GamepadKey, normalized: Float) {
        val nowPressed = normalized > 0.30f
        if (key == GamepadKey.LT && nowPressed != ltPressed) {
            ltPressed = nowPressed
            handleSyntheticKey(GamepadKey.LT, nowPressed)
        } else if (key == GamepadKey.RT && nowPressed != rtPressed) {
            rtPressed = nowPressed
            handleSyntheticKey(GamepadKey.RT, nowPressed)
        }
    }

    private fun handleSyntheticKey(key: GamepadKey, pressed: Boolean) {
        if (recordingKey && pressed) {
            recordedKeyCode = key.evdevCode
            return
        }
        handleDigitalCode(key.evdevCode, pressed)
    }

    private fun handleDigitalCode(evdevCode: Int, pressed: Boolean) {
        val nodes = profile?.nodes ?: return
        for (node in nodes) {
            if (node.type == MappingType.BUTTON && node.resolvedKeyCode() == evdevCode) {
                val x = node.normX * screenW
                val y = node.normY * screenH
                if (pressed) {
                    touchEngine.pointerDown(node.id, x, y)
                } else {
                    touchEngine.pointerUp(node.id)
                }
            }
        }
    }

    private fun tickSticksAndMouse() {
        val currentProfile = profile ?: return
        val minDim = min(screenW, screenH).toFloat()

        for (node in currentProfile.nodes) {
            when (node.type) {
                MappingType.LEFT_STICK -> tickLeftStickAndWasd(node, minDim)
                MappingType.RIGHT_STICK_CAMERA -> tickRightCameraAndMouse(node, minDim)
                MappingType.BUTTON -> Unit
            }
        }
    }

    private fun tickLeftStickAndWasd(node: MappingNode, minDim: Float) {
        val cx = node.normX * screenW
        val cy = node.normY * screenH
        val baseRadius = node.normRadius * minDim

        val tuning = effectiveTuning()
        val dz = if (tuning == ControllerTuningPreset.CUSTOM) node.deadzone else tuning.leftDeadzone

        val gpMag = hypot(leftX.toDouble(), leftY.toDouble()).toFloat()
        if (gpMag >= dz) {
            val clampedMag = gpMag.coerceAtMost(1f)
            val scale = (clampedMag - dz) / (1f - dz).coerceAtLeast(0.01f)
            val tx = (cx + (leftX / gpMag) * scale * baseRadius).coerceIn(1f, screenW - 1f)
            val ty = (cy + (leftY / gpMag) * scale * baseRadius).coerceIn(1f, screenH - 1f)
            if (!touchEngine.isPointerActive(node.id)) {
                touchEngine.pointerDown(node.id, cx, cy)
            }
            touchEngine.pointerMove(node.id, tx, ty)
            return
        }

        if (node.enableWasd) {
            val wx = (if (keyD) 1f else 0f) - (if (keyA) 1f else 0f)
            val wy = (if (keyS) 1f else 0f) - (if (keyW) 1f else 0f)
            if (wx != 0f || wy != 0f) {
                val wMag = hypot(wx.toDouble(), wy.toDouble()).toFloat()
                val amplitude = when {
                    keyWalkMod -> node.resolvedWalkScale()
                    keySprintMod -> node.resolvedSprintScale()
                    else -> 1.0f
                }
                val tx = (cx + (wx / wMag) * baseRadius * amplitude).coerceIn(1f, screenW - 1f)
                val ty = (cy + (wy / wMag) * baseRadius * amplitude).coerceIn(1f, screenH - 1f)
                if (!touchEngine.isPointerActive(node.id)) {
                    touchEngine.pointerDown(node.id, cx, cy)
                }
                touchEngine.pointerMove(node.id, tx, ty)
                return
            }
        }

        if (touchEngine.isPointerActive(node.id)) {
            touchEngine.pointerUp(node.id)
        }
    }

    private fun tickRightCameraAndMouse(node: MappingNode, minDim: Float) {
        val cx = node.normX * screenW
        val cy = node.normY * screenH
        val maxRadius = (node.normRadius * minDim).coerceAtLeast(60f)

        // 1. Mouse relative camera
        var mDx = 0f
        var mDy = 0f
        var mouseIdleMs = Long.MAX_VALUE
        if (mouseAimLocked) {
            synchronized(mouseLock) {
                mDx = pendingMouseDx
                mDy = pendingMouseDy
                pendingMouseDx = 0f
                pendingMouseDy = 0f
                if (lastMouseMoveMs > 0L) {
                    mouseIdleMs = SystemClock.uptimeMillis() - lastMouseMoveMs
                }
            }
        }

        if (mDx != 0f || mDy != 0f) {
            val sens = node.resolvedMouseSensitivity()
            val stepX = mDx * sens
            val stepY = (if (node.invertY) -mDy else mDy) * sens
            advanceCameraPointer(node.id, cx, cy, maxRadius, stepX, stepY)
            return
        }

        // 2. Gamepad right stick with Expo curve + EMA smoothing at 120Hz
        val tuning = effectiveTuning()
        val dz = if (tuning == ControllerTuningPreset.CUSTOM) node.deadzone else tuning.rightDeadzone
        val gamma = if (tuning == ControllerTuningPreset.CUSTOM) node.resolvedCurveGamma() else tuning.curveGamma
        val alpha = if (tuning == ControllerTuningPreset.CUSTOM) node.resolvedSmoothingAlpha() else tuning.smoothingAlpha

        val rawRx = rightX
        val rawRy = if (node.invertY) -rightY else rightY
        val rawMag = hypot(rawRx.toDouble(), rawRy.toDouble()).toFloat()

        if (rawMag >= dz) {
            smoothRightX += alpha * (rawRx - smoothRightX)
            smoothRightY += alpha * (rawRy - smoothRightY)
            val sMag = hypot(smoothRightX.toDouble(), smoothRightY.toDouble()).toFloat().coerceAtLeast(0.001f)
            val normScale = ((sMag.coerceAtMost(1f) - dz) / (1f - dz).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            // Nonlinear Expo curve: gentle micro-aim at small deflection, full speed at outer rim
            val curvedScale = normScale.toDouble().pow(gamma.toDouble()).toFloat()
            // Multiply by 0.5f because tick runs at 120Hz (8ms) instead of 60Hz (16ms)
            val stepX = (smoothRightX / sMag) * curvedScale * node.sensitivity * 0.5f
            val stepY = (smoothRightY / sMag) * curvedScale * node.sensitivity * 0.5f
            advanceCameraPointer(node.id, cx, cy, maxRadius, stepX, stepY)
            return
        } else {
            smoothRightX = 0f
            smoothRightY = 0f
        }

        if (camActive && (!mouseAimLocked || mouseIdleMs > 180L)) {
            touchEngine.pointerUp(node.id)
            camActive = false
        }
    }

    private fun advanceCameraPointer(
        nodeId: String,
        cx: Float,
        cy: Float,
        maxRadius: Float,
        stepX: Float,
        stepY: Float
    ) {
        if (!camActive) {
            camCurX = cx
            camCurY = cy
            touchEngine.pointerDown(nodeId, camCurX, camCurY)
            camActive = true
        }

        val nextX = camCurX + stepX
        val nextY = camCurY + stepY
        val distFromCenter = hypot((nextX - cx).toDouble(), (nextY - cy).toDouble()).toFloat()

        if (distFromCenter > maxRadius || nextX <= 5f || nextX >= screenW - 5f || nextY <= 5f || nextY >= screenH - 5f) {
            touchEngine.pointerUp(nodeId)
            camCurX = cx
            camCurY = cy
            touchEngine.pointerDown(nodeId, camCurX, camCurY)
        } else {
            camCurX = nextX
            camCurY = nextY
            touchEngine.pointerMove(nodeId, camCurX, camCurY)
        }
    }

    private fun releaseCameraFinger() {
        val nodes = profile?.nodes ?: return
        for (node in nodes) {
            if (node.type == MappingType.RIGHT_STICK_CAMERA) {
                touchEngine.pointerUp(node.id)
            }
        }
        camActive = false
    }
}
