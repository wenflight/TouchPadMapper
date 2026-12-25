package com.touchpadmapper.service

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.Display
import java.util.Locale

data class DeviceContext(
    val screenKey: String,
    val screenLabel: String,
    val inputKey: String,
    val inputLabel: String,
    val targetDisplayId: Int
) {
    val deviceKey: String get() = "$screenKey|$inputKey"
    val displayLabel: String get() = "$screenLabel · $inputLabel"
}

data class DeviceSlotOption(
    val deviceKey: String,
    val deviceLabel: String,
    val screenKey: String
)

data class LaunchableApp(
    val packageName: String,
    val appName: String,
    val icon: Drawable
)

object DeviceContextHelper {

    fun detectCurrentContext(
        context: Context,
        configuredDisplayId: Int,
        rawInputDevicesText: String?
    ): DeviceContext {
        val display = DisplayTargetHelper.resolveTargetDisplay(context, configuredDisplayId)
        val (w, h) = DisplayTargetHelper.getDisplayDimensions(context, display)

        val screenKey: String
        val screenLabel: String
        if (display.displayId == Display.DEFAULT_DISPLAY) {
            screenKey = "main"
            screenLabel = "主屏(${w}×${h})"
        } else {
            screenKey = "ext:${w}x${h}"
            screenLabel = "副屏(${w}×${h})"
        }

        val (inputKey, inputLabel) = parseInputDevice(rawInputDevicesText)
        return DeviceContext(
            screenKey = screenKey,
            screenLabel = screenLabel,
            inputKey = inputKey,
            inputLabel = inputLabel,
            targetDisplayId = display.displayId
        )
    }

    private fun parseInputDevice(rawText: String?): Pair<String, String> {
        if (rawText.isNullOrBlank()) {
            return "default" to "未连接外设"
        }
        val lower = rawText.lowercase(Locale.ROOT)
        return when {
            lower.contains("gamesir") || lower.contains("x5 lite") || lower.contains("x5lite") ->
                "gamesir_x5" to "盖世小鸡 X5"
            lower.contains("xiaomi") || lower.contains("xm_gamepad") || lower.contains("mi ") ->
                "xiaomi_bt" to "小米蓝牙手柄"
            lower.contains("xbox") || lower.contains("x-box") ->
                "xbox" to "Xbox 手柄"
            lower.contains("dualsense") || lower.contains("dualshock") || lower.contains("sony") ->
                "ps" to "PS 手柄"
            lower.contains("pro controller") || lower.contains("nintendo") || lower.contains("switch") ->
                "switch" to "Switch 手柄"
            lower.contains("gamepad") || lower.contains("joystick") || lower.contains("controller") || lower.contains("手柄") ->
                "gamepad" to "通用手柄"
            lower.contains("keyboard") || lower.contains("mouse") || lower.contains("键盘") || lower.contains("鼠标") ->
                "kbm" to "键鼠"
            else ->
                "default" to "默认输入"
        }
    }

    fun buildDeviceSlotOptions(current: DeviceContext): List<DeviceSlotOption> {
        val list = mutableListOf(
            DeviceSlotOption(
                deviceKey = current.deviceKey,
                deviceLabel = current.displayLabel,
                screenKey = current.screenKey
            ),
            DeviceSlotOption(
                deviceKey = "${current.screenKey}|*",
                deviceLabel = "${current.screenLabel}（任意外设）",
                screenKey = current.screenKey
            )
        )
        val presets = listOf(
            DeviceSlotOption("main|gamesir_x5", "主屏 · 盖世小鸡 X5", "main"),
            DeviceSlotOption("main|xiaomi_bt", "主屏 · 小米蓝牙手柄", "main"),
            DeviceSlotOption("main|kbm", "主屏 · 键鼠", "main"),
            DeviceSlotOption("main|*", "主屏（任意外设）", "main"),
            DeviceSlotOption("ext|gamesir_x5", "外接副屏 · 盖世小鸡 X5", "ext"),
            DeviceSlotOption("ext|xiaomi_bt", "外接副屏 · 小米蓝牙手柄", "ext"),
            DeviceSlotOption("ext|kbm", "外接副屏 · 键鼠", "ext")
        )
        for (p in presets) {
            if (list.none { it.deviceKey == p.deviceKey }) {
                list.add(p)
            }
        }
        return list
    }

    fun listLaunchableApps(context: Context, excludePackage: String = context.packageName): List<LaunchableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val seen = mutableSetOf<String>()
        val result = mutableListOf<LaunchableApp>()
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == excludePackage || !seen.add(pkg)) continue
            val label = info.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrEmpty() } ?: pkg
            val icon = info.loadIcon(pm)
            result.add(LaunchableApp(packageName = pkg, appName = label, icon = icon))
        }
        return result.sortedBy { it.appName.lowercase(Locale.ROOT) }
    }

    fun launchGame(context: Context, packageName: String, targetDisplayId: Int): Boolean {
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val resolvedDisplay = DisplayTargetHelper.resolveTargetDisplay(context, targetDisplayId)
        return try {
            if (resolvedDisplay.displayId != Display.DEFAULT_DISPLAY) {
                val options = ActivityOptions.makeBasic().apply {
                    launchDisplayId = resolvedDisplay.displayId
                }
                context.startActivity(launchIntent, options.toBundle())
            } else {
                context.startActivity(launchIntent)
            }
            true
        } catch (_: Throwable) {
            try {
                context.startActivity(launchIntent)
                true
            } catch (_: Throwable) {
                false
            }
        }
    }
}
