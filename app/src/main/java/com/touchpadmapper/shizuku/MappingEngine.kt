package com.touchpadmapper.shizuku

import com.touchpadmapper.model.GamepadKey
import com.touchpadmapper.model.MappingNode
import com.touchpadmapper.model.MappingProfile
import com.touchpadmapper.model.MappingType
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlin.math.min

/**
 * Translates raw evdev gamepad events into concurrent multi-touch screen gestures:
 * - BUTTON: press/hold/release at normalized screen coordinates
 * - LEFT_STICK: virtual wheel with anchor-down + radial drag + deadzone
 * - RIGHT_STICK_CAMERA: 60Hz relative camera pan with automatic boundary recenter
 */
class MappingEngine(
    private val touchEngine: MultiTouchEngine
) : GamepadEventListener {

    @Volatile
    private var profile: MappingProfile? = null
    @Volatile
    private var screenW: Int = 2400
    @Volatile
    private var screenH: Int = 1080

    // Normalized stick states in [-1, 1]
    @Volatile private var leftX = 0f
    @Volatile private var leftY = 0f
    @Volatile private var rightX = 0f
    @Volatile private var rightY = 0f

    // Trigger & D-Pad digital threshold tracking
    private var ltPressed = false
    private var rtPressed = false
    private var hatX = 0
    private var hatY = 0

    // Right-stick camera virtual finger cursor
    private var camActive = false
    private var camCurX = 0f
    private var camCurY = 0f

    private var ticker: ScheduledExecutorService? = null

    fun configure(newProfile: MappingProfile, width: Int, height: Int) {
        profile = newProfile
        screenW = width.coerceAtLeast(1)
        screenH = height.coerceAtLeast(1)
    }

    fun startLoop() {
        stopLoop()
        ticker = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "CameraStickTicker").apply { isDaemon = true }
        }.also { exec ->
            exec.scheduleAtFixedRate({ tickSticks() }, 0L, 16L, TimeUnit.MILLISECONDS)
        }
    }

    fun stopLoop() {
        ticker?.shutdownNow()
        ticker = null
        camActive = false
        touchEngine.releaseAll()
    }

    override fun onKeyEvent(evdevCode: Int, pressed: Boolean) {
        val key = GamepadKey.fromEvdevCode(evdevCode) ?: return
        handleDigitalKey(key, pressed)
    }

    override fun onAxisEvent(axisCode: Int, value: Int, calibration: AxisCalibration?) {
        val cal = calibration ?: AxisCalibration(0, 65535, 256)
        when (axisCode) {
            EvdevGamepadReader.ABS_X -> leftX = cal.normalizeSigned(value)
            EvdevGamepadReader.ABS_Y -> leftY = cal.normalizeSigned(value)

            // Xbox / Switch / DualSense right stick mappings
            EvdevGamepadReader.ABS_Z -> {
                // On Xbox Bluetooth, ABS_Z is Right-X; on USB Xbox it can be LT (0..255/1023)
                if (cal.max >= 32767) {
                    rightX = cal.normalizeSigned(value)
                } else {
                    handleTrigger(GamepadKey.LT, cal.normalizeUnsigned(value))
                }
            }
            EvdevGamepadReader.ABS_RX -> rightX = cal.normalizeSigned(value)
            EvdevGamepadReader.ABS_RY -> rightY = cal.normalizeSigned(value)
            EvdevGamepadReader.ABS_RZ -> {
                if (cal.max >= 32767) {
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
                    if (prev == -1) handleDigitalKey(GamepadKey.DPAD_LEFT, false)
                    if (prev == 1) handleDigitalKey(GamepadKey.DPAD_RIGHT, false)
                    if (hatX == -1) handleDigitalKey(GamepadKey.DPAD_LEFT, true)
                    if (hatX == 1) handleDigitalKey(GamepadKey.DPAD_RIGHT, true)
                }
            }
            EvdevGamepadReader.ABS_HAT0Y -> {
                val prev = hatY
                hatY = value.coerceIn(-1, 1)
                if (prev != hatY) {
                    if (prev == -1) handleDigitalKey(GamepadKey.DPAD_UP, false)
                    if (prev == 1) handleDigitalKey(GamepadKey.DPAD_DOWN, false)
                    if (hatY == -1) handleDigitalKey(GamepadKey.DPAD_UP, true)
                    if (hatY == 1) handleDigitalKey(GamepadKey.DPAD_DOWN, true)
                }
            }
        }
    }

    private fun handleTrigger(key: GamepadKey, normalized: Float) {
        val nowPressed = normalized > 0.35f
        if (key == GamepadKey.LT && nowPressed != ltPressed) {
            ltPressed = nowPressed
            handleDigitalKey(GamepadKey.LT, nowPressed)
        } else if (key == GamepadKey.RT && nowPressed != rtPressed) {
            rtPressed = nowPressed
            handleDigitalKey(GamepadKey.RT, nowPressed)
        }
    }

    private fun handleDigitalKey(key: GamepadKey, pressed: Boolean) {
        val nodes = profile?.nodes ?: return
        for (node in nodes) {
            if (node.type == MappingType.BUTTON && node.key == key) {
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

    private fun tickSticks() {
        val currentProfile = profile ?: return
        val minDim = min(screenW, screenH).toFloat()

        for (node in currentProfile.nodes) {
            when (node.type) {
                MappingType.LEFT_STICK -> tickLeftStick(node, minDim)
                MappingType.RIGHT_STICK_CAMERA -> tickRightCamera(node, minDim)
                MappingType.BUTTON -> Unit
            }
        }
    }

    private fun tickLeftStick(node: MappingNode, minDim: Float) {
        val cx = node.normX * screenW
        val cy = node.normY * screenH
        val radius = node.normRadius * minDim

        val mag = hypot(leftX.toDouble(), leftY.toDouble()).toFloat()
        if (mag < node.deadzone) {
            if (touchEngine.isPointerActive(node.id)) {
                touchEngine.pointerUp(node.id)
            }
            return
        }

        val clampedMag = mag.coerceAtMost(1f)
        val scale = (clampedMag - node.deadzone) / (1f - node.deadzone).coerceAtLeast(0.01f)
        val dirX = leftX / mag
        val dirY = leftY / mag
        val tx = (cx + dirX * scale * radius).coerceIn(1f, screenW - 1f)
        val ty = (cy + dirY * scale * radius).coerceIn(1f, screenH - 1f)

        if (!touchEngine.isPointerActive(node.id)) {
            // Anchor down at wheel center first so in-game floating joysticks lock properly
            touchEngine.pointerDown(node.id, cx, cy)
        }
        touchEngine.pointerMove(node.id, tx, ty)
    }

    private fun tickRightCamera(node: MappingNode, minDim: Float) {
        val cx = node.normX * screenW
        val cy = node.normY * screenH
        val maxRadius = (node.normRadius * minDim).coerceAtLeast(60f)

        val rx = rightX
        val ry = if (node.invertY) -rightY else rightY
        val mag = hypot(rx.toDouble(), ry.toDouble()).toFloat()

        if (mag < node.deadzone) {
            if (camActive) {
                touchEngine.pointerUp(node.id)
                camActive = false
            }
            return
        }

        val scale = ((mag.coerceAtMost(1f) - node.deadzone) / (1f - node.deadzone).coerceAtLeast(0.01f))
        val stepX = (rx / mag) * scale * node.sensitivity
        val stepY = (ry / mag) * scale * node.sensitivity

        if (!camActive) {
            camCurX = cx
            camCurY = cy
            touchEngine.pointerDown(node.id, camCurX, camCurY)
            camActive = true
        }

        val nextX = camCurX + stepX
        val nextY = camCurY + stepY
        val distFromCenter = hypot((nextX - cx).toDouble(), (nextY - cy).toDouble()).toFloat()

        if (distFromCenter > maxRadius || nextX <= 5f || nextX >= screenW - 5f || nextY <= 5f || nextY >= screenH - 5f) {
            // Seamlessly lift and re-anchor at center for infinite 360-degree camera panning
            touchEngine.pointerUp(node.id)
            camCurX = cx
            camCurY = cy
            touchEngine.pointerDown(node.id, camCurX, camCurY)
        } else {
            camCurX = nextX
            camCurY = nextY
            touchEngine.pointerMove(node.id, camCurX, camCurY)
        }
    }
}
