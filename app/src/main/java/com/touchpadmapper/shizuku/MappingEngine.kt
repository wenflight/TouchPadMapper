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
 * - Unified digital + analog trigger mapping (BTN_TL2/BTN_TR2 + ABS_BRAKE/ABS_GAS/ABS_Z/ABS_RZ)
 * - Cutout/inset-aware viewport mapping so overlay button positions match injected touch coordinates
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
    @Volatile
    private var viewportOffsetX: Int = 0
    @Volatile
    private var viewportOffsetY: Int = 0
    @Volatile
    private var viewportW: Int = 0
    @Volatile
    private var viewportH: Int = 0

    // Auto-detected hardware preset based on attached gamepad name
    @Volatile
    private var autoDetectedPreset: ControllerTuningPreset = ControllerTuningPreset.AUTO

    @Volatile
    private var recordingKey = false
    @Volatile
    private var recordedKeyCode = 0

    @Volatile
    private var lastInputDebugInfo: String = "尚未收到按键事件"
    @Volatile
    private var buttonHitCount: Int = 0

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

    // Unified digital + analog trigger states so they never overwrite each other
    private val triggerLock = Any()
    private var ltDigitalPressed = false
    private var ltAnalogPressed = false
    private var ltEffectivePressed = false
    private var rtDigitalPressed = false
    private var rtAnalogPressed = false
    private var rtEffectivePressed = false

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

    fun configureViewport(offsetX: Int, offsetY: Int, width: Int, height: Int) {
        viewportOffsetX = offsetX
        viewportOffsetY = offsetY
        viewportW = width.coerceAtLeast(0)
        viewportH = height.coerceAtLeast(0)
    }

    fun getLastInputDebugInfo(): String = lastInputDebugInfo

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
        keyW = false
        keyA = false
        keyS = false
        keyD = false
        keyWalkMod = false
        keySprintMod = false
        hatX = 0
        hatY = 0
        synchronized(triggerLock) {
            ltDigitalPressed = false
            ltAnalogPressed = false
            ltEffectivePressed = false
            rtDigitalPressed = false
            rtAnalogPressed = false
            rtEffectivePressed = false
        }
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

    override fun onKeyEvent(device: InputDeviceInfo, evdevCode: Int, pressed: Boolean) {
        // Handle digital triggers (BTN_TL2 312 / BTN_TR2 313) through unified trigger state
        if (evdevCode == InputKeyRegistry.BTN_TL2) {
            if (recordingKey && pressed) {
                recordedKeyCode = GamepadKey.LT.evdevCode
                return
            }
            updateTriggerState(isLeft = true, digital = pressed, sourceName = device.name, rawCode = evdevCode)
            return
        }
        if (evdevCode == InputKeyRegistry.BTN_TR2) {
            if (recordingKey && pressed) {
                recordedKeyCode = GamepadKey.RT.evdevCode
                return
            }
            updateTriggerState(isLeft = false, digital = pressed, sourceName = device.name, rawCode = evdevCode)
            return
        }

        // Legacy HID joystick button codes (288..299) when gamepad lacks standard BTN_SOUTH/EAST
        if (device.usesLegacyJoystickButtons && evdevCode in 288..299) {
            val mappedLegacy = when (evdevCode) {
                288 -> GamepadKey.A.evdevCode
                289 -> GamepadKey.B.evdevCode
                290 -> GamepadKey.X.evdevCode
                291 -> GamepadKey.Y.evdevCode
                292 -> GamepadKey.LB.evdevCode
                293 -> GamepadKey.RB.evdevCode
                294 -> {
                    if (recordingKey && pressed) {
                        recordedKeyCode = GamepadKey.LT.evdevCode
                        return
                    }
                    updateTriggerState(isLeft = true, digital = pressed, sourceName = device.name, rawCode = evdevCode)
                    return
                }
                295 -> {
                    if (recordingKey && pressed) {
                        recordedKeyCode = GamepadKey.RT.evdevCode
                        return
                    }
                    updateTriggerState(isLeft = false, digital = pressed, sourceName = device.name, rawCode = evdevCode)
                    return
                }
                296 -> GamepadKey.SELECT.evdevCode
                297 -> GamepadKey.START.evdevCode
                298 -> GamepadKey.L3.evdevCode
                299 -> GamepadKey.R3.evdevCode
                else -> evdevCode
            }
            if (recordingKey && pressed) {
                recordedKeyCode = mappedLegacy
                return
            }
            handleDigitalCode(mappedLegacy, pressed, sourceName = device.name, rawCode = evdevCode)
            return
        }

        val normalizedCode = when (evdevCode) {
            InputKeyRegistry.BTN_DPAD_UP -> GamepadKey.DPAD_UP.evdevCode
            InputKeyRegistry.BTN_DPAD_DOWN -> GamepadKey.DPAD_DOWN.evdevCode
            InputKeyRegistry.BTN_DPAD_LEFT -> GamepadKey.DPAD_LEFT.evdevCode
            InputKeyRegistry.BTN_DPAD_RIGHT -> GamepadKey.DPAD_RIGHT.evdevCode
            InputKeyRegistry.KEY_BACK ->
                if (InputDeviceKind.GAMEPAD in device.kinds) GamepadKey.SELECT.evdevCode else evdevCode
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

        handleDigitalCode(normalizedCode, pressed, sourceName = device.name, rawCode = evdevCode)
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
                    updateTriggerState(
                        isLeft = true,
                        analog = cal.normalizeUnsigned(value) > 0.30f,
                        sourceName = device.name,
                        rawCode = axisCode
                    )
                }
            }
            EvdevGamepadReader.ABS_RZ -> {
                if (!device.hasRxRy) {
                    rightY = cal.normalizeSigned(value)
                } else {
                    updateTriggerState(
                        isLeft = false,
                        analog = cal.normalizeUnsigned(value) > 0.30f,
                        sourceName = device.name,
                        rawCode = axisCode
                    )
                }
            }

            EvdevGamepadReader.ABS_BRAKE -> updateTriggerState(
                isLeft = true,
                analog = cal.normalizeUnsigned(value) > 0.30f,
                sourceName = device.name,
                rawCode = axisCode
            )
            EvdevGamepadReader.ABS_GAS -> updateTriggerState(
                isLeft = false,
                analog = cal.normalizeUnsigned(value) > 0.30f,
                sourceName = device.name,
                rawCode = axisCode
            )

            EvdevGamepadReader.ABS_HAT0X -> {
                val prev = hatX
                hatX = value.coerceIn(-1, 1)
                if (prev != hatX) {
                    if (prev == -1) handleSyntheticKey(GamepadKey.DPAD_LEFT, false, device.name)
                    if (prev == 1) handleSyntheticKey(GamepadKey.DPAD_RIGHT, false, device.name)
                    if (hatX == -1) handleSyntheticKey(GamepadKey.DPAD_LEFT, true, device.name)
                    if (hatX == 1) handleSyntheticKey(GamepadKey.DPAD_RIGHT, true, device.name)
                }
            }
            EvdevGamepadReader.ABS_HAT0Y -> {
                val prev = hatY
                hatY = value.coerceIn(-1, 1)
                if (prev != hatY) {
                    if (prev == -1) handleSyntheticKey(GamepadKey.DPAD_UP, false, device.name)
                    if (prev == 1) handleSyntheticKey(GamepadKey.DPAD_DOWN, false, device.name)
                    if (hatY == -1) handleSyntheticKey(GamepadKey.DPAD_UP, true, device.name)
                    if (hatY == 1) handleSyntheticKey(GamepadKey.DPAD_DOWN, true, device.name)
                }
            }
        }
    }

    private fun effectiveTuning(): ControllerTuningPreset {
        val selected = profile?.resolvedTuningPreset() ?: ControllerTuningPreset.AUTO
        return if (selected == ControllerTuningPreset.AUTO) autoDetectedPreset else selected
    }

    private fun updateTriggerState(
        isLeft: Boolean,
        digital: Boolean? = null,
        analog: Boolean? = null,
        sourceName: String = "",
        rawCode: Int = 0
    ) {
        val shouldEmit: Boolean? = synchronized(triggerLock) {
            if (isLeft) {
                if (digital != null) ltDigitalPressed = digital
                if (analog != null) ltAnalogPressed = analog
                val eff = ltDigitalPressed || ltAnalogPressed
                if (eff != ltEffectivePressed) {
                    ltEffectivePressed = eff
                    eff
                } else null
            } else {
                if (digital != null) rtDigitalPressed = digital
                if (analog != null) rtAnalogPressed = analog
                val eff = rtDigitalPressed || rtAnalogPressed
                if (eff != rtEffectivePressed) {
                    rtEffectivePressed = eff
                    eff
                } else null
            }
        }
        if (shouldEmit != null) {
            val key = if (isLeft) GamepadKey.LT else GamepadKey.RT
            handleDigitalCode(key.evdevCode, shouldEmit, sourceName = sourceName, rawCode = rawCode)
        }
    }

    private fun handleSyntheticKey(key: GamepadKey, pressed: Boolean, sourceName: String = "") {
        if (recordingKey && pressed) {
            recordedKeyCode = key.evdevCode
            return
        }
        handleDigitalCode(key.evdevCode, pressed, sourceName = sourceName, rawCode = key.evdevCode)
    }

    private fun toScreenX(normX: Float): Float {
        val vw = if (viewportW > 0) viewportW else screenW
        return (viewportOffsetX + normX * vw).coerceIn(1f, (screenW - 1).coerceAtLeast(1).toFloat())
    }

    private fun toScreenY(normY: Float): Float {
        val vh = if (viewportH > 0) viewportH else screenH
        return (viewportOffsetY + normY * vh).coerceIn(1f, (screenH - 1).coerceAtLeast(1).toFloat())
    }

    private fun handleDigitalCode(
        evdevCode: Int,
        pressed: Boolean,
        sourceName: String = "",
        rawCode: Int = evdevCode
    ) {
        val nodes = profile?.nodes ?: return
        var matched = 0
        val coordsList = mutableListOf<String>()
        for (node in nodes) {
            if (node.type == MappingType.BUTTON && node.resolvedKeyCode() == evdevCode) {
                matched++
                val x = toScreenX(node.normX)
                val y = toScreenY(node.normY)
                coordsList.add("(${x.toInt()},${y.toInt()})")
                if (pressed) {
                    touchEngine.pointerDown(node.id, x, y)
                } else {
                    touchEngine.pointerUp(node.id)
                }
            }
        }
        if (pressed) buttonHitCount++
        val vw = if (viewportW > 0) viewportW else screenW
        val vh = if (viewportH > 0) viewportH else screenH
        val stateLabel = if (pressed) "按下" else "抬起"
        val matchHint = if (matched > 0) {
            "命中 $matched 个键位 → ${coordsList.joinToString(",")}"
        } else {
            "未匹配到按键节点（请核对键码）"
        }
        lastInputDebugInfo = buildString {
            append("最近按键 #$buttonHitCount [$stateLabel] raw=$rawCode -> mapped=$evdevCode")
            if (sourceName.isNotEmpty()) append(" ($sourceName)")
            append("\n$matchHint")
            append("\n屏幕=${screenW}×${screenH} 视口=(${viewportOffsetX},${viewportOffsetY}) ${vw}×${vh}")
            append("\n注入状态=${touchEngine.lastInjectStatus}")
        }
    }

    private fun tickSticksAndMouse() {
        val currentProfile = profile ?: return
        val vw = if (viewportW > 0) viewportW else screenW
        val vh = if (viewportH > 0) viewportH else screenH
        val minDim = min(vw, vh).toFloat()

        for (node in currentProfile.nodes) {
            when (node.type) {
                MappingType.LEFT_STICK -> tickLeftStickAndWasd(node, minDim)
                MappingType.RIGHT_STICK_CAMERA -> tickRightCameraAndMouse(node, minDim)
                MappingType.BUTTON -> Unit
            }
        }
    }

    private fun tickLeftStickAndWasd(node: MappingNode, minDim: Float) {
        val cx = toScreenX(node.normX)
        val cy = toScreenY(node.normY)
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
        val cx = toScreenX(node.normX)
        val cy = toScreenY(node.normY)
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
