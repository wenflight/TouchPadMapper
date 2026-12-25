package com.touchpadmapper.model

import android.graphics.Color
import java.util.UUID

enum class MappingType {
    BUTTON,
    LEFT_STICK,
    RIGHT_STICK_CAMERA
}

enum class ControllerTuningPreset(
    val displayName: String,
    val leftDeadzone: Float,
    val rightDeadzone: Float,
    val curveGamma: Float,
    val smoothingAlpha: Float
) {
    AUTO("自动识别手柄调校（推荐）", 0.10f, 0.10f, 1.70f, 0.55f),
    GAMESIR_X5_LITE("盖世小鸡 X5 Lite（霍尔低死区 + 高跟手）", 0.07f, 0.07f, 1.60f, 0.72f),
    XIAOMI_BT("小米蓝牙游戏手柄（蓝牙防抖平滑）", 0.13f, 0.13f, 1.85f, 0.42f),
    CUSTOM("手动自定义参数", 0.12f, 0.12f, 1.60f, 0.60f)
}

enum class IconStyle(val displayName: String) {
    XBOX("Xbox 按键标志"),
    PLAYSTATION("PlayStation 按键标志"),
    SWITCH("Switch 按键标志");

    fun labelFor(key: GamepadKey): String = when (this) {
        XBOX -> when (key) {
            GamepadKey.A -> "A"
            GamepadKey.B -> "B"
            GamepadKey.X -> "X"
            GamepadKey.Y -> "Y"
            GamepadKey.LB -> "LB"
            GamepadKey.RB -> "RB"
            GamepadKey.LT -> "LT"
            GamepadKey.RT -> "RT"
            GamepadKey.L3 -> "LS"
            GamepadKey.R3 -> "RS"
            GamepadKey.SELECT -> "View"
            GamepadKey.START -> "Menu"
            GamepadKey.DPAD_UP -> "↑"
            GamepadKey.DPAD_DOWN -> "↓"
            GamepadKey.DPAD_LEFT -> "←"
            GamepadKey.DPAD_RIGHT -> "→"
            GamepadKey.NONE -> "?"
        }
        PLAYSTATION -> when (key) {
            GamepadKey.A -> "✕"
            GamepadKey.B -> "○"
            GamepadKey.X -> "□"
            GamepadKey.Y -> "△"
            GamepadKey.LB -> "L1"
            GamepadKey.RB -> "R1"
            GamepadKey.LT -> "L2"
            GamepadKey.RT -> "R2"
            GamepadKey.L3 -> "L3"
            GamepadKey.R3 -> "R3"
            GamepadKey.SELECT -> "Share"
            GamepadKey.START -> "Opts"
            GamepadKey.DPAD_UP -> "↑"
            GamepadKey.DPAD_DOWN -> "↓"
            GamepadKey.DPAD_LEFT -> "←"
            GamepadKey.DPAD_RIGHT -> "→"
            GamepadKey.NONE -> "?"
        }
        SWITCH -> when (key) {
            GamepadKey.A -> "B"
            GamepadKey.B -> "A"
            GamepadKey.X -> "Y"
            GamepadKey.Y -> "X"
            GamepadKey.LB -> "L"
            GamepadKey.RB -> "R"
            GamepadKey.LT -> "ZL"
            GamepadKey.RT -> "ZR"
            GamepadKey.L3 -> "LS"
            GamepadKey.R3 -> "RS"
            GamepadKey.SELECT -> "-"
            GamepadKey.START -> "+"
            GamepadKey.DPAD_UP -> "↑"
            GamepadKey.DPAD_DOWN -> "↓"
            GamepadKey.DPAD_LEFT -> "←"
            GamepadKey.DPAD_RIGHT -> "→"
            GamepadKey.NONE -> "?"
        }
    }

    fun accentColorFor(key: GamepadKey): Int = when (this) {
        XBOX -> when (key) {
            GamepadKey.A -> Color.rgb(34, 197, 94)
            GamepadKey.B -> Color.rgb(239, 68, 68)
            GamepadKey.X -> Color.rgb(59, 130, 246)
            GamepadKey.Y -> Color.rgb(234, 179, 8)
            else -> Color.rgb(51, 65, 85)
        }
        PLAYSTATION -> when (key) {
            GamepadKey.A -> Color.rgb(96, 165, 250)
            GamepadKey.B -> Color.rgb(248, 113, 113)
            GamepadKey.X -> Color.rgb(244, 114, 182)
            GamepadKey.Y -> Color.rgb(74, 222, 128)
            else -> Color.rgb(49, 46, 129)
        }
        SWITCH -> when (key) {
            GamepadKey.A, GamepadKey.B, GamepadKey.X, GamepadKey.Y -> Color.rgb(230, 0, 18)
            GamepadKey.LB, GamepadKey.LT -> Color.rgb(14, 165, 233)
            GamepadKey.RB, GamepadKey.RT -> Color.rgb(244, 63, 94)
            else -> Color.rgb(55, 65, 81)
        }
    }

    fun leftStickLabel(): String = when (this) {
        XBOX -> "LS"
        PLAYSTATION -> "L3"
        SWITCH -> "L"
    }

    fun rightStickLabel(): String = when (this) {
        XBOX -> "RS"
        PLAYSTATION -> "R3"
        SWITCH -> "R"
    }
}

enum class OverlayDisplayMode(val displayName: String) {
    MINI_BADGE("最小化小图标（方便核对位置）"),
    AUTO_HIDE("几秒后自动隐藏"),
    ALWAYS_SHOW("常驻半透明显示")
}

enum class GamepadKey(val evdevCode: Int, val label: String) {
    A(304, "A"),
    B(305, "B"),
    X(307, "X"),
    Y(308, "Y"),
    LB(310, "LB"),
    RB(311, "RB"),
    SELECT(314, "View"),
    START(315, "Menu"),
    L3(317, "L3"),
    R3(318, "R3"),
    LT(-1001, "LT"),
    RT(-1002, "RT"),
    DPAD_UP(-1003, "↑"),
    DPAD_DOWN(-1004, "↓"),
    DPAD_LEFT(-1005, "←"),
    DPAD_RIGHT(-1006, "→"),
    NONE(0, "未绑定");

    companion object {
        fun fromEvdevCode(code: Int): GamepadKey? = entries.firstOrNull { it.evdevCode == code }
        fun bindableKeys(): List<GamepadKey> = entries.filter { it != NONE }
    }
}

object InputKeyRegistry {
    const val KEY_ESC = 1
    const val KEY_1 = 2
    const val KEY_2 = 3
    const val KEY_3 = 4
    const val KEY_4 = 5
    const val KEY_5 = 6
    const val KEY_6 = 7
    const val KEY_7 = 8
    const val KEY_8 = 9
    const val KEY_9 = 10
    const val KEY_0 = 11
    const val KEY_TAB = 15
    const val KEY_Q = 16
    const val KEY_W = 17
    const val KEY_E = 18
    const val KEY_R = 19
    const val KEY_T = 20
    const val KEY_Y = 21
    const val KEY_U = 22
    const val KEY_I = 23
    const val KEY_O = 24
    const val KEY_P = 25
    const val KEY_ENTER = 28
    const val KEY_LEFTCTRL = 29
    const val KEY_A = 30
    const val KEY_S = 31
    const val KEY_D = 32
    const val KEY_F = 33
    const val KEY_G = 34
    const val KEY_H = 35
    const val KEY_J = 36
    const val KEY_K = 37
    const val KEY_L = 38
    const val KEY_GRAVE = 41
    const val KEY_LEFTSHIFT = 42
    const val KEY_Z = 44
    const val KEY_X = 45
    const val KEY_C = 46
    const val KEY_V = 47
    const val KEY_B = 48
    const val KEY_N = 49
    const val KEY_M = 50
    const val KEY_LEFTALT = 56
    const val KEY_SPACE = 57
    const val KEY_CAPSLOCK = 58
    const val KEY_UP = 103
    const val KEY_LEFT = 105
    const val KEY_RIGHT = 106
    const val KEY_DOWN = 108

    const val BTN_LEFT = 272
    const val BTN_RIGHT = 273
    const val BTN_MIDDLE = 274
    const val BTN_SIDE = 275
    const val BTN_EXTRA = 276

    // Digital trigger evdev codes emitted by GameSir X5 Lite & Xiaomi BT Gamepad
    const val BTN_TL2 = 312
    const val BTN_TR2 = 313

    // Additional gamepad / navigation evdev codes
    const val KEY_BACK = 158
    const val BTN_C = 306
    const val BTN_Z = 309
    const val BTN_MODE = 316
    const val BTN_DPAD_UP = 544
    const val BTN_DPAD_DOWN = 545
    const val BTN_DPAD_LEFT = 546
    const val BTN_DPAD_RIGHT = 547

    private val keyboardAndMouseLabels: Map<Int, String> = mapOf(
        KEY_ESC to "Esc",
        KEY_1 to "1", KEY_2 to "2", KEY_3 to "3", KEY_4 to "4", KEY_5 to "5",
        KEY_6 to "6", KEY_7 to "7", KEY_8 to "8", KEY_9 to "9", KEY_0 to "0",
        KEY_TAB to "Tab",
        KEY_Q to "Q", KEY_W to "W", KEY_E to "E", KEY_R to "R", KEY_T to "T",
        KEY_Y to "Y", KEY_U to "U", KEY_I to "I", KEY_O to "O", KEY_P to "P",
        KEY_ENTER to "Ent", KEY_LEFTCTRL to "Ctrl",
        KEY_A to "A", KEY_S to "S", KEY_D to "D", KEY_F to "F", KEY_G to "G",
        KEY_H to "H", KEY_J to "J", KEY_K to "K", KEY_L to "L",
        KEY_GRAVE to "~", KEY_LEFTSHIFT to "Shf",
        KEY_Z to "Z", KEY_X to "X", KEY_C to "C", KEY_V to "V", KEY_B to "B",
        KEY_N to "N", KEY_M to "M",
        KEY_LEFTALT to "Alt", KEY_SPACE to "Spc", KEY_CAPSLOCK to "Caps",
        KEY_UP to "↑", KEY_DOWN to "↓", KEY_LEFT to "←", KEY_RIGHT to "→",
        BTN_LEFT to "左键", BTN_RIGHT to "右键", BTN_MIDDLE to "中键",
        BTN_SIDE to "侧键1", BTN_EXTRA to "侧键2"
    )

    val mouseAimToggleOptions: List<Pair<Int, String>> = listOf(
        KEY_GRAVE to "~ 键（左上角波浪键）",
        BTN_MIDDLE to "鼠标中键（滚轮按下）",
        KEY_LEFTALT to "左 Alt 键",
        KEY_TAB to "Tab 键",
        KEY_CAPSLOCK to "CapsLock 键"
    )

    fun isKeyboardOrMouseCode(code: Int): Boolean = code in keyboardAndMouseLabels

    fun labelFor(code: Int, style: IconStyle): String {
        val gp = GamepadKey.fromEvdevCode(code)
        if (gp != null && gp != GamepadKey.NONE) {
            return style.labelFor(gp)
        }
        keyboardAndMouseLabels[code]?.let { return it }
        return when {
            code == BTN_C -> "C"
            code == BTN_Z -> "Z"
            code == BTN_MODE -> "Home"
            code == KEY_BACK -> "Back"
            code in 288..303 -> "J${code - 287}"
            code == 0 -> "?"
            else -> "K$code"
        }
    }

    fun accentColorFor(code: Int, style: IconStyle): Int {
        val gp = GamepadKey.fromEvdevCode(code)
        if (gp != null && gp != GamepadKey.NONE) {
            return style.accentColorFor(gp)
        }
        return when (code) {
            BTN_LEFT, BTN_RIGHT, BTN_MIDDLE, BTN_SIDE, BTN_EXTRA -> Color.rgb(139, 92, 246)
            else -> Color.rgb(14, 165, 233)
        }
    }
}

data class MappingNode(
    val id: String = UUID.randomUUID().toString(),
    val type: MappingType,
    val key: GamepadKey = GamepadKey.NONE,
    var keyCode: Int = 0,
    var normX: Float,
    var normY: Float,
    var normRadius: Float = 0.14f,
    var deadzone: Float = 0.10f,
    var sensitivity: Float = 28f,
    var mouseSensitivity: Float = 1.2f,
    /** Expo response curve exponent for right stick (1.0 = linear, 1.6-2.0 = fine micro-aim + fast turn). */
    var curveGamma: Float = 1.70f,
    /** EMA smoothing alpha for right stick (0.35 = ultra-smooth for BT, 0.75 = crisp for wired Hall). */
    var smoothingAlpha: Float = 0.55f,
    var invertY: Boolean = false,
    var enableWasd: Boolean = true,
    var walkScale: Float = 0.40f,
    var sprintScale: Float = 1.20f
) {
    fun resolvedKeyCode(): Int {
        if (keyCode != 0) return keyCode
        val k: GamepadKey? = key
        return k?.evdevCode ?: 0
    }
    fun resolvedMouseSensitivity(): Float = if (mouseSensitivity > 0.05f) mouseSensitivity else 1.2f
    fun resolvedCurveGamma(): Float = if (curveGamma in 1.0f..3.0f) curveGamma else 1.70f
    fun resolvedSmoothingAlpha(): Float = if (smoothingAlpha in 0.15f..1.0f) smoothingAlpha else 0.55f
    fun resolvedWalkScale(): Float = if (walkScale in 0.15f..0.85f) walkScale else 0.40f
    fun resolvedSprintScale(): Float = if (sprintScale in 1.0f..1.5f) sprintScale else 1.20f
}

data class MappingProfile(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var nodes: MutableList<MappingNode> = mutableListOf(),
    var iconStyle: IconStyle? = IconStyle.XBOX,
    var displayMode: OverlayDisplayMode? = OverlayDisplayMode.MINI_BADGE,
    var tuningPreset: ControllerTuningPreset? = ControllerTuningPreset.AUTO,
    var autoHideSeconds: Int = 5,
    var miniBadgeAlpha: Float = 0.65f,
    var mouseAimToggleKeyCode: Int = InputKeyRegistry.KEY_GRAVE,
    /** 0 = 主屏/镜像投屏, -1 = 自动优先外接扩展屏, >0 = 指定副屏 displayId */
    var targetDisplayId: Int = 0,
    /** 可选：所属游戏包名（为空表示通用配置） */
    var gamePackageName: String? = null,
    /** 可选：适用设备标签（例如 "主屏 · 盖世小鸡 X5"） */
    var deviceTag: String? = null
) {
    fun resolvedIconStyle(): IconStyle = iconStyle ?: IconStyle.XBOX
    fun resolvedDisplayMode(): OverlayDisplayMode = displayMode ?: OverlayDisplayMode.MINI_BADGE
    fun resolvedTuningPreset(): ControllerTuningPreset = tuningPreset ?: ControllerTuningPreset.AUTO
    fun resolvedAutoHideSeconds(): Int = if (autoHideSeconds in 1..60) autoHideSeconds else 5
    fun resolvedMiniBadgeAlpha(): Float = if (miniBadgeAlpha in 0.15f..1.0f) miniBadgeAlpha else 0.65f
    fun resolvedMouseAimToggleKey(): Int =
        if (mouseAimToggleKeyCode != 0) mouseAimToggleKeyCode else InputKeyRegistry.KEY_GRAVE
    fun resolvedTargetDisplayId(): Int = if (targetDisplayId >= -1) targetDisplayId else 0

    fun deepCopy(
        newName: String,
        newGamePackageName: String? = gamePackageName,
        newDeviceTag: String? = deviceTag
    ): MappingProfile = MappingProfile(
        id = UUID.randomUUID().toString(),
        name = newName,
        nodes = nodes.map { it.copy(id = UUID.randomUUID().toString()) }.toMutableList(),
        iconStyle = iconStyle,
        displayMode = displayMode,
        tuningPreset = tuningPreset,
        autoHideSeconds = autoHideSeconds,
        miniBadgeAlpha = miniBadgeAlpha,
        mouseAimToggleKeyCode = mouseAimToggleKeyCode,
        targetDisplayId = targetDisplayId,
        gamePackageName = newGamePackageName,
        deviceTag = newDeviceTag
    )

    companion object {
        const val DISPLAY_ID_AUTO_EXTERNAL = -1

        fun createDefault3DActionPreset(name: String = "3D 手柄动作预设"): MappingProfile {
            return MappingProfile(
                name = name,
                iconStyle = IconStyle.XBOX,
                displayMode = OverlayDisplayMode.MINI_BADGE,
                tuningPreset = ControllerTuningPreset.AUTO,
                autoHideSeconds = 5,
                miniBadgeAlpha = 0.65f,
                mouseAimToggleKeyCode = InputKeyRegistry.KEY_GRAVE,
                nodes = mutableListOf(
                    MappingNode(
                        type = MappingType.LEFT_STICK,
                        normX = 0.16f,
                        normY = 0.72f,
                        normRadius = 0.15f,
                        deadzone = 0.08f,
                        enableWasd = true,
                        walkScale = 0.40f,
                        sprintScale = 1.20f
                    ),
                    MappingNode(
                        type = MappingType.RIGHT_STICK_CAMERA,
                        normX = 0.65f,
                        normY = 0.45f,
                        normRadius = 0.22f,
                        deadzone = 0.08f,
                        sensitivity = 28f,
                        mouseSensitivity = 1.2f,
                        curveGamma = 1.70f,
                        smoothingAlpha = 0.55f,
                        invertY = false
                    ),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.A, keyCode = GamepadKey.A.evdevCode, normX = 0.86f, normY = 0.78f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.B, keyCode = GamepadKey.B.evdevCode, normX = 0.92f, normY = 0.64f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.X, keyCode = GamepadKey.X.evdevCode, normX = 0.78f, normY = 0.66f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.Y, keyCode = GamepadKey.Y.evdevCode, normX = 0.84f, normY = 0.52f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.RB, keyCode = GamepadKey.RB.evdevCode, normX = 0.73f, normY = 0.79f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.RT, keyCode = GamepadKey.RT.evdevCode, normX = 0.89f, normY = 0.40f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.LB, keyCode = GamepadKey.LB.evdevCode, normX = 0.12f, normY = 0.36f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.LT, keyCode = GamepadKey.LT.evdevCode, normX = 0.22f, normY = 0.36f)
                )
            )
        }

        fun createDefaultKeyboardMousePreset(name: String = "3D 键鼠动作预设"): MappingProfile {
            return MappingProfile(
                name = name,
                iconStyle = IconStyle.XBOX,
                displayMode = OverlayDisplayMode.MINI_BADGE,
                tuningPreset = ControllerTuningPreset.AUTO,
                autoHideSeconds = 5,
                miniBadgeAlpha = 0.65f,
                mouseAimToggleKeyCode = InputKeyRegistry.KEY_GRAVE,
                nodes = mutableListOf(
                    MappingNode(
                        type = MappingType.LEFT_STICK,
                        normX = 0.16f,
                        normY = 0.72f,
                        normRadius = 0.15f,
                        enableWasd = true,
                        walkScale = 0.40f,
                        sprintScale = 1.20f
                    ),
                    MappingNode(
                        type = MappingType.RIGHT_STICK_CAMERA,
                        normX = 0.65f,
                        normY = 0.45f,
                        normRadius = 0.24f,
                        sensitivity = 28f,
                        mouseSensitivity = 1.2f
                    ),
                    MappingNode(type = MappingType.BUTTON, keyCode = InputKeyRegistry.BTN_LEFT, normX = 0.86f, normY = 0.78f),
                    MappingNode(type = MappingType.BUTTON, keyCode = InputKeyRegistry.BTN_RIGHT, normX = 0.92f, normY = 0.64f),
                    MappingNode(type = MappingType.BUTTON, keyCode = InputKeyRegistry.KEY_SPACE, normX = 0.78f, normY = 0.82f),
                    MappingNode(type = MappingType.BUTTON, keyCode = InputKeyRegistry.KEY_E, normX = 0.78f, normY = 0.66f),
                    MappingNode(type = MappingType.BUTTON, keyCode = InputKeyRegistry.KEY_Q, normX = 0.84f, normY = 0.52f),
                    MappingNode(type = MappingType.BUTTON, keyCode = InputKeyRegistry.KEY_F, normX = 0.68f, normY = 0.56f),
                    MappingNode(type = MappingType.BUTTON, keyCode = InputKeyRegistry.KEY_1, normX = 0.91f, normY = 0.22f),
                    MappingNode(type = MappingType.BUTTON, keyCode = InputKeyRegistry.KEY_2, normX = 0.91f, normY = 0.34f)
                )
            )
        }
    }
}

data class DeviceBinding(
    val deviceKey: String,
    var deviceLabel: String,
    var profileId: String,
    var screenKey: String = ""
)

data class GameEntry(
    val packageName: String,
    var appName: String,
    /** 该游戏关联的多套配置 ID */
    var profileIds: MutableList<String> = mutableListOf(),
    /** 默认配置 ID（当没有命中具体设备记忆时使用） */
    var defaultProfileId: String? = null,
    /** 不同设备环境对应的配置记忆 */
    var deviceBindings: MutableList<DeviceBinding> = mutableListOf(),
    /** 上次从 App 启动该游戏的时间戳 */
    var lastLaunchedAt: Long = 0L,
    /** 上次启动时的设备标签 */
    var lastDeviceLabel: String? = null
) {
    fun safeProfileIds(): MutableList<String> = profileIds
    fun safeDeviceBindings(): MutableList<DeviceBinding> = deviceBindings
}
