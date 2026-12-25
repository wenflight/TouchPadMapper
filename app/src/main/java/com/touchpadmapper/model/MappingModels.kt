package com.touchpadmapper.model

import android.graphics.Color
import java.util.UUID

enum class MappingType {
    BUTTON,
    LEFT_STICK,
    RIGHT_STICK_CAMERA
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
            // Physical face-button positions on Nintendo Switch (South=B, East=A, West=Y, North=X)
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
            GamepadKey.A -> Color.rgb(34, 197, 94)    // Green
            GamepadKey.B -> Color.rgb(239, 68, 68)    // Red
            GamepadKey.X -> Color.rgb(59, 130, 246)   // Blue
            GamepadKey.Y -> Color.rgb(234, 179, 8)    // Yellow
            else -> Color.rgb(51, 65, 85)
        }
        PLAYSTATION -> when (key) {
            GamepadKey.A -> Color.rgb(96, 165, 250)   // Cross Blue
            GamepadKey.B -> Color.rgb(248, 113, 113)  // Circle Coral Red
            GamepadKey.X -> Color.rgb(244, 114, 182)  // Square Pink
            GamepadKey.Y -> Color.rgb(74, 222, 128)   // Triangle Mint Green
            else -> Color.rgb(49, 46, 129)
        }
        SWITCH -> when (key) {
            GamepadKey.A, GamepadKey.B, GamepadKey.X, GamepadKey.Y -> Color.rgb(230, 0, 18) // Switch Red
            GamepadKey.LB, GamepadKey.LT -> Color.rgb(14, 165, 233) // Left Joy-Con Blue
            GamepadKey.RB, GamepadKey.RT -> Color.rgb(244, 63, 94)  // Right Joy-Con Red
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

/**
 * Linux evdev key codes (from linux/input-event-codes.h) for standard HID gamepads
 * plus synthetic codes for triggers/D-Pad.
 */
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

data class MappingNode(
    val id: String = UUID.randomUUID().toString(),
    val type: MappingType,
    val key: GamepadKey = GamepadKey.NONE,
    var normX: Float,
    var normY: Float,
    var normRadius: Float = 0.14f,
    var deadzone: Float = 0.15f,
    var sensitivity: Float = 26f,
    var invertY: Boolean = false
)

data class MappingProfile(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var nodes: MutableList<MappingNode> = mutableListOf(),
    var iconStyle: IconStyle? = IconStyle.XBOX,
    var displayMode: OverlayDisplayMode? = OverlayDisplayMode.MINI_BADGE,
    var autoHideSeconds: Int = 5,
    var miniBadgeAlpha: Float = 0.65f
) {
    fun resolvedIconStyle(): IconStyle = iconStyle ?: IconStyle.XBOX
    fun resolvedDisplayMode(): OverlayDisplayMode = displayMode ?: OverlayDisplayMode.MINI_BADGE
    fun resolvedAutoHideSeconds(): Int = if (autoHideSeconds in 1..60) autoHideSeconds else 5
    fun resolvedMiniBadgeAlpha(): Float = if (miniBadgeAlpha in 0.15f..1.0f) miniBadgeAlpha else 0.65f

    companion object {
        fun createDefault3DActionPreset(name: String = "3D 动作游戏预设"): MappingProfile {
            return MappingProfile(
                name = name,
                iconStyle = IconStyle.XBOX,
                displayMode = OverlayDisplayMode.MINI_BADGE,
                autoHideSeconds = 5,
                miniBadgeAlpha = 0.65f,
                nodes = mutableListOf(
                    MappingNode(
                        type = MappingType.LEFT_STICK,
                        normX = 0.16f,
                        normY = 0.72f,
                        normRadius = 0.15f,
                        deadzone = 0.15f
                    ),
                    MappingNode(
                        type = MappingType.RIGHT_STICK_CAMERA,
                        normX = 0.65f,
                        normY = 0.45f,
                        normRadius = 0.22f,
                        deadzone = 0.15f,
                        sensitivity = 28f,
                        invertY = false
                    ),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.A, normX = 0.86f, normY = 0.78f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.B, normX = 0.92f, normY = 0.64f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.X, normX = 0.78f, normY = 0.66f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.Y, normX = 0.84f, normY = 0.52f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.RB, normX = 0.73f, normY = 0.79f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.RT, normX = 0.89f, normY = 0.40f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.LB, normX = 0.12f, normY = 0.36f),
                    MappingNode(type = MappingType.BUTTON, key = GamepadKey.LT, normX = 0.22f, normY = 0.36f)
                )
            )
        }
    }
}
