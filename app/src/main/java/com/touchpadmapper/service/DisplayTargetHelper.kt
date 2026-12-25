package com.touchpadmapper.service

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.WindowManager
import com.touchpadmapper.model.MappingProfile

data class DisplayOption(
    val displayId: Int,
    val label: String,
    val width: Int,
    val height: Int
)

object DisplayTargetHelper {

    fun listDisplayOptions(context: Context): List<DisplayOption> {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val displays = dm.displays.sortedBy { it.displayId }
        val options = mutableListOf<DisplayOption>()

        val defaultDisplay = displays.firstOrNull { it.displayId == Display.DEFAULT_DISPLAY }
        if (defaultDisplay != null) {
            val (w, h) = getDisplayDimensions(context, defaultDisplay)
            options.add(
                DisplayOption(
                    displayId = Display.DEFAULT_DISPLAY,
                    label = "主屏 / 镜像投屏 [ID:0] (${w}×${h})",
                    width = w,
                    height = h
                )
            )
        } else {
            options.add(
                DisplayOption(
                    displayId = Display.DEFAULT_DISPLAY,
                    label = "主屏 / 镜像投屏 [ID:0]",
                    width = 0,
                    height = 0
                )
            )
        }

        val externals = displays.filter { it.displayId != Display.DEFAULT_DISPLAY }
        for (disp in externals) {
            val (w, h) = getDisplayDimensions(context, disp)
            val name = disp.name?.takeIf { it.isNotBlank() } ?: "外接显示器"
            val stateHint = if (disp.state == Display.STATE_OFF) " · 熄屏" else ""
            options.add(
                DisplayOption(
                    displayId = disp.displayId,
                    label = "扩展副屏: $name [ID:${disp.displayId}] (${w}×${h})$stateHint",
                    width = w,
                    height = h
                )
            )
        }

        val autoHint = if (externals.isNotEmpty()) {
            val firstExt = externals.first()
            "自动优先外接副屏（当前命中 ID:${firstExt.displayId}）"
        } else {
            "自动优先外接副屏（当前无外接，回落主屏）"
        }
        options.add(
            DisplayOption(
                displayId = MappingProfile.DISPLAY_ID_AUTO_EXTERNAL,
                label = autoHint,
                width = 0,
                height = 0
            )
        )
        return options
    }

    fun resolveTargetDisplay(context: Context, configuredDisplayId: Int): Display {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val displays = dm.displays

        if (configuredDisplayId == MappingProfile.DISPLAY_ID_AUTO_EXTERNAL) {
            val activeExternal = displays.firstOrNull {
                it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF
            } ?: displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
            if (activeExternal != null) return activeExternal
        } else if (configuredDisplayId > Display.DEFAULT_DISPLAY) {
            val exact = dm.getDisplay(configuredDisplayId)
            if (exact != null) return exact
        }

        return dm.getDisplay(Display.DEFAULT_DISPLAY) ?: displays.first()
    }

    fun getDisplayDimensions(context: Context, display: Display): Pair<Int, Int> {
        val size = Point()
        try {
            @Suppress("DEPRECATION")
            display.getRealSize(size)
            if (size.x > 0 && size.y > 0) {
                return size.x to size.y
            }
        } catch (_: Throwable) {
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val dispCtx = context.createDisplayContext(display)
                val wm = dispCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val bounds = wm.currentWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            }
        } catch (_: Throwable) {
        }
        return size.x.coerceAtLeast(1) to size.y.coerceAtLeast(1)
    }

    fun createDisplayWindowManager(context: Context, display: Display): Pair<Context, WindowManager> {
        if (display.displayId == Display.DEFAULT_DISPLAY) {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            return context to wm
        }
        val dispCtx = context.createDisplayContext(display)
        val winCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                dispCtx.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            } catch (_: Throwable) {
                dispCtx
            }
        } else {
            dispCtx
        }
        val wm = winCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return winCtx to wm
    }

    fun formatShortDisplayLabel(display: Display): String {
        return if (display.displayId == Display.DEFAULT_DISPLAY) {
            "主屏 [ID:0]"
        } else {
            val name = display.name?.takeIf { it.isNotBlank() } ?: "副屏"
            "$name [ID:${display.displayId}]"
        }
    }
}
