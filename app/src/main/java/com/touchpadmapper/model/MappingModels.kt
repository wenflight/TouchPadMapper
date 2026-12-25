package com.touchpadmapper.model

import java.util.UUID

enum class MappingType {
    BUTTON,
    LEFT_STICK,
    RIGHT_STICK_CAMERA
}

/**
 * Linux evdev key codes (from linux/input-event-codes.h) for standard HID gamepads
 * (Xbox, PlayStation, Switch Pro, Flydigi, GameSir, etc.) plus synthetic codes for triggers/D-Pad.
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

/**
 * Coordinates (normX, normY) are normalized to [0f, 1f] of the active screen width/height
 * so layouts adapt cleanly across resolutions and aspect ratios.
 */
data class MappingNode(
    val id: String = UUID.randomUUID().toString(),
    val type: MappingType,
    val key: GamepadKey = GamepadKey.NONE,
    var normX: Float,
    var normY: Float,
    /** Normalized radius relative to min(screenWidth, screenHeight). */
    var normRadius: Float = 0.14f,
    var deadzone: Float = 0.15f,
    /** Camera swipe pixels per 16ms tick at full right-stick deflection. */
    var sensitivity: Float = 26f,
    var invertY: Boolean = false
)

data class MappingProfile(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var nodes: MutableList<MappingNode> = mutableListOf()
) {
    companion object {
        fun createDefault3DActionPreset(name: String = "3D 动作游戏预设"): MappingProfile {
            return MappingProfile(
                name = name,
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
