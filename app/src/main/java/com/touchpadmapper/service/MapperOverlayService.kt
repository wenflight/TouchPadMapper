package com.touchpadmapper.service

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.touchpadmapper.R
import com.touchpadmapper.data.ProfileRepository
import com.touchpadmapper.model.ControllerTuningPreset
import com.touchpadmapper.model.GamepadKey
import com.touchpadmapper.model.IconStyle
import com.touchpadmapper.model.InputKeyRegistry
import com.touchpadmapper.model.MappingNode
import com.touchpadmapper.model.MappingProfile
import com.touchpadmapper.model.MappingType
import com.touchpadmapper.model.OverlayDisplayMode
import com.touchpadmapper.overlay.OverlayEditorView
import com.touchpadmapper.shizuku.ShizukuBridge
import com.touchpadmapper.ui.MainActivity
import kotlin.math.abs

class MapperOverlayService : Service() {

    private lateinit var displayManager: DisplayManager
    private lateinit var windowManager: WindowManager
    private lateinit var overlayContext: Context
    private lateinit var repository: ProfileRepository
    private lateinit var activeProfile: MappingProfile

    private var activeDisplayId: Int = Display.DEFAULT_DISPLAY
    private var overlayAttachedToTarget: Boolean = true

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            mainHandler.post { handleDisplayTopologyChanged("检测到新屏幕 [ID:$displayId]") }
        }

        override fun onDisplayRemoved(displayId: Int) {
            mainHandler.post { handleDisplayTopologyChanged("屏幕 [ID:$displayId] 已断开") }
        }

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == activeDisplayId) {
                mainHandler.post {
                    syncConfigToShizuku()
                    canvasView?.invalidate()
                }
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val delayedSyncRunnable = Runnable {
        syncConfigToShizuku()
    }
    private val autoHideRunnable = Runnable {
        if (!isEditMode) {
            canvasView?.animate()?.alpha(0f)?.setDuration(250L)?.withEndAction {
                if (!isEditMode) {
                    canvasView?.visibility = View.GONE
                    canvasView?.alpha = 1f
                }
            }?.start()
        }
    }

    private var canvasView: OverlayEditorView? = null
    private var canvasParams: WindowManager.LayoutParams? = null

    private var toolbarContainer: HorizontalScrollView? = null
    private var floatingBubble: TextView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var isEditMode = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        overlayContext = this
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        repository = ProfileRepository(this)
        activeProfile = repository.getActiveProfile()

        displayManager.registerDisplayListener(displayListener, mainHandler)
        attachOverlaysForTargetDisplay()
        startForeground(NOTIF_ID, buildNotification())
        startShizukuCapture()
        applyPlayModeVisuals()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        activeProfile = repository.getActiveProfile()
        val desiredDisplay = DisplayTargetHelper.resolveTargetDisplay(this, activeProfile.resolvedTargetDisplayId())
        if (desiredDisplay.displayId != activeDisplayId) {
            reattachOverlaysForCurrentTarget()
        } else {
            applyProfileToCanvas()
            syncConfigToShizuku()
        }
        if (!isEditMode) {
            applyPlayModeVisuals()
        }
        updateNotification()
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncConfigToShizuku()
        canvasView?.invalidate()
    }

    override fun onDestroy() {
        super.onDestroy()
        cancelAutoHide()
        mainHandler.removeCallbacks(delayedSyncRunnable)
        try {
            displayManager.unregisterDisplayListener(displayListener)
        } catch (_: Throwable) {
        }
        try {
            ShizukuBridge.injector?.stopCapture()
        } catch (_: Throwable) {
        }
        removeOverlayViews()
    }

    private fun handleDisplayTopologyChanged(reason: String) {
        val resolved = DisplayTargetHelper.resolveTargetDisplay(this, activeProfile.resolvedTargetDisplayId())
        if (resolved.displayId != activeDisplayId) {
            Toast.makeText(
                this,
                "$reason，已切换目标屏幕为 ${DisplayTargetHelper.formatShortDisplayLabel(resolved)}",
                Toast.LENGTH_SHORT
            ).show()
            reattachOverlaysForCurrentTarget()
        } else {
            syncConfigToShizuku()
        }
    }

    private fun attachOverlaysForTargetDisplay() {
        val targetDisplay = DisplayTargetHelper.resolveTargetDisplay(this, activeProfile.resolvedTargetDisplayId())
        activeDisplayId = targetDisplay.displayId
        val (dispCtx, dispWm) = DisplayTargetHelper.createDisplayWindowManager(this, targetDisplay)
        overlayContext = dispCtx
        windowManager = dispWm
        overlayAttachedToTarget = true

        try {
            setupOverlayCanvas()
            setupFloatingBubble()
        } catch (t: Throwable) {
            removeOverlayViews()
            overlayContext = this
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            overlayAttachedToTarget = false
            setupOverlayCanvas()
            setupFloatingBubble()
            if (activeDisplayId != Display.DEFAULT_DISPLAY) {
                Toast.makeText(
                    this,
                    "副屏暂不支持悬浮窗，控制球保留在主屏，触控仍注入副屏 [ID:$activeDisplayId]",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun reattachOverlaysForCurrentTarget() {
        val wasEditMode = isEditMode
        isEditMode = false
        removeOverlayViews()
        attachOverlaysForTargetDisplay()
        syncConfigToShizuku()
        updateNotification()
        if (wasEditMode) {
            toggleEditMode()
        } else {
            applyPlayModeVisuals()
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val channelId = "touchpad_mapper_channel"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                channelId,
                "手柄/键鼠触控映射服务",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MapperOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("触控映射运行中 · 目标屏幕 ID:$activeDisplayId")
            .setContentText("120Hz 注入 · 点悬浮球编辑/切屏 · 长按临时查看位置")
            .setContentIntent(openIntent)
            .addAction(0, "停止", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun setupOverlayCanvas() {
        val view = OverlayEditorView(
            context = overlayContext,
            onNodeTapped = { node -> showNodeConfigDialog(node) },
            onNodesMoved = {
                repository.saveProfile(activeProfile)
                syncConfigToShizuku()
            },
            onNodeDeleted = { node ->
                activeProfile.nodes.removeAll { it.id == node.id }
                repository.saveProfile(activeProfile)
                syncConfigToShizuku()
                canvasView?.invalidate()
                Toast.makeText(this, "已删除映射节点", Toast.LENGTH_SHORT).show()
            }
        )
        canvasView = view
        applyProfileToCanvas()
        view.editMode = false

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        view.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
                syncConfigToShizuku()
                mainHandler.removeCallbacks(delayedSyncRunnable)
                mainHandler.postDelayed(delayedSyncRunnable, 250L)
            }
        }
        canvasParams = params
        windowManager.addView(view, params)
    }

    private fun applyProfileToCanvas() {
        canvasView?.let { v ->
            v.nodes = activeProfile.nodes
            v.iconStyle = activeProfile.resolvedIconStyle()
            v.miniBadgeMode = activeProfile.resolvedDisplayMode() == OverlayDisplayMode.MINI_BADGE
            v.badgeAlpha = activeProfile.resolvedMiniBadgeAlpha()
            v.invalidate()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingBubble() {
        val bubble = TextView(overlayContext).apply {
            text = "🎮"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(185, 15, 23, 42))
                setStroke(3, Color.argb(220, 56, 189, 248))
            }
        }
        val sizePx = (44 * overlayContext.resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = 140
        }

        var initX = 0
        var initY = 0
        var downRawX = 0f
        var downRawY = 0f
        var dragging = false
        var longPressTriggered = false

        val longPressRunnable = Runnable {
            if (!dragging && !isEditMode) {
                longPressTriggered = true
                peekMappingOverlay()
            }
        }

        bubble.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragging = false
                    longPressTriggered = false
                    mainHandler.postDelayed(longPressRunnable, 450L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        dragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    params.x = initX + dx
                    params.y = initY + dy
                    windowManager.updateViewLayout(bubble, params)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (!dragging && !longPressTriggered) {
                        toggleEditMode()
                    }
                    true
                }
                else -> false
            }
        }

        floatingBubble = bubble
        bubbleParams = params
        windowManager.addView(bubble, params)
    }

    private fun peekMappingOverlay() {
        val view = canvasView ?: return
        cancelAutoHide()
        view.animate().cancel()
        view.alpha = 1f
        view.visibility = View.VISIBLE
        view.invalidate()
        Toast.makeText(this, "临时预览键位（3秒后恢复）", Toast.LENGTH_SHORT).show()
        if (activeProfile.resolvedDisplayMode() == OverlayDisplayMode.AUTO_HIDE) {
            mainHandler.postDelayed(autoHideRunnable, 3000L)
        }
    }

    private fun toggleEditMode() {
        isEditMode = !isEditMode
        val view = canvasView ?: return
        val params = canvasParams ?: return

        cancelAutoHide()
        view.animate().cancel()
        view.alpha = 1f
        view.editMode = isEditMode

        params.flags = if (isEditMode) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        windowManager.updateViewLayout(view, params)

        if (isEditMode) {
            view.visibility = View.VISIBLE
            showEditorToolbar()
        } else {
            hideEditorToolbar()
            repository.saveProfile(activeProfile)
            syncConfigToShizuku()
            applyPlayModeVisuals()
        }
    }

    private fun applyPlayModeVisuals() {
        val view = canvasView ?: return
        cancelAutoHide()
        view.animate().cancel()
        view.alpha = 1f

        when (activeProfile.resolvedDisplayMode()) {
            OverlayDisplayMode.MINI_BADGE -> {
                view.miniBadgeMode = true
                view.badgeAlpha = activeProfile.resolvedMiniBadgeAlpha()
                view.visibility = View.VISIBLE
                view.invalidate()
            }
            OverlayDisplayMode.AUTO_HIDE -> {
                view.miniBadgeMode = false
                view.badgeAlpha = 0.7f
                view.visibility = View.VISIBLE
                view.invalidate()
                val delayMs = activeProfile.resolvedAutoHideSeconds() * 1000L
                mainHandler.postDelayed(autoHideRunnable, delayMs)
            }
            OverlayDisplayMode.ALWAYS_SHOW -> {
                view.miniBadgeMode = false
                view.badgeAlpha = activeProfile.resolvedMiniBadgeAlpha()
                view.visibility = View.VISIBLE
                view.invalidate()
            }
        }
    }

    private fun cancelAutoHide() {
        mainHandler.removeCallbacks(autoHideRunnable)
    }

    private fun showEditorToolbar() {
        if (toolbarContainer != null) return
        val bar = LinearLayout(overlayContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 8)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(Color.argb(230, 15, 23, 42))
                setStroke(2, Color.argb(160, 56, 189, 248))
            }
        }

        fun addBarButton(label: String, textColor: Int = Color.WHITE, onClick: () -> Unit) {
            val btn = Button(overlayContext).apply {
                text = label
                textSize = 12f
                isAllCaps = false
                setTextColor(textColor)
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(16, 6, 16, 6)
                minWidth = 0
                minimumWidth = 0
                setOnClickListener { onClick() }
            }
            bar.addView(btn)
        }

        addBarButton("+按键") {
            val key = nextUnusedKey()
            val newNode = MappingNode(
                type = MappingType.BUTTON,
                key = key,
                keyCode = key.evdevCode,
                normX = 0.5f,
                normY = 0.5f
            )
            activeProfile.nodes.add(newNode)
            repository.saveProfile(activeProfile)
            syncConfigToShizuku()
            canvasView?.invalidate()
            showNodeConfigDialog(newNode)
        }
        addBarButton("+左轮盘/WASD") {
            if (activeProfile.nodes.none { it.type == MappingType.LEFT_STICK }) {
                activeProfile.nodes.add(
                    MappingNode(type = MappingType.LEFT_STICK, normX = 0.2f, normY = 0.7f, enableWasd = true)
                )
                repository.saveProfile(activeProfile)
                syncConfigToShizuku()
                canvasView?.invalidate()
            } else {
                Toast.makeText(this, "已存在左摇杆/WASD 轮盘，可直接拖动或点按设置", Toast.LENGTH_SHORT).show()
            }
        }
        addBarButton("+右视角/鼠标") {
            if (activeProfile.nodes.none { it.type == MappingType.RIGHT_STICK_CAMERA }) {
                activeProfile.nodes.add(
                    MappingNode(type = MappingType.RIGHT_STICK_CAMERA, normX = 0.65f, normY = 0.45f)
                )
                repository.saveProfile(activeProfile)
                syncConfigToShizuku()
                canvasView?.invalidate()
            } else {
                Toast.makeText(this, "已存在右视角/鼠标节点，可直接拖动或点按设置", Toast.LENGTH_SHORT).show()
            }
        }
        addBarButton("目标屏幕", Color.rgb(250, 204, 21)) {
            showTargetDisplayDialog()
        }
        addBarButton("手感/外观", Color.rgb(125, 211, 252)) {
            showAppearanceDialog()
        }
        addBarButton("按键诊断", Color.rgb(196, 181, 253)) {
            showInputDiagnosticsDialog()
        }
        addBarButton("完成", Color.rgb(74, 222, 128)) {
            toggleEditMode()
        }
        addBarButton("退出", Color.rgb(248, 113, 113)) {
            stopSelf()
        }

        val scroll = HorizontalScrollView(overlayContext).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 24
        }
        toolbarContainer = scroll
        windowManager.addView(scroll, params)
    }

    private fun hideEditorToolbar() {
        toolbarContainer?.let {
            try { windowManager.removeView(it) } catch (_: Throwable) {}
        }
        toolbarContainer = null
    }

    private fun nextUnusedKey(): GamepadKey {
        val used = activeProfile.nodes
            .filter { it.type == MappingType.BUTTON }
            .map { it.resolvedKeyCode() }
            .toSet()
        return GamepadKey.bindableKeys().firstOrNull { it.evdevCode !in used } ?: GamepadKey.A
    }

    private fun showAppearanceDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 24, 44, 16)
        }

        // Controller feel tuning preset
        container.addView(TextView(this).apply {
            text = "手柄手感调校（死区 / 视角曲线 / 防抖）"
            textSize = 14f
        })
        val tuningGroup = RadioGroup(this)
        val tunings = ControllerTuningPreset.entries
        tunings.forEachIndexed { idx, preset ->
            tuningGroup.addView(RadioButton(this).apply {
                id = 4000 + idx
                text = preset.displayName
                isChecked = preset == activeProfile.resolvedTuningPreset()
            })
        }
        container.addView(tuningGroup)

        container.addView(TextView(this).apply {
            text = "\n按键标志风格"
            textSize = 14f
        })
        val styleGroup = RadioGroup(this)
        val styles = IconStyle.entries
        styles.forEachIndexed { idx, style ->
            styleGroup.addView(RadioButton(this).apply {
                id = 1000 + idx
                text = style.displayName
                isChecked = style == activeProfile.resolvedIconStyle()
            })
        }
        container.addView(styleGroup)

        container.addView(TextView(this).apply {
            text = "\n游玩时悬浮窗显示方式"
            textSize = 14f
        })
        val modeGroup = RadioGroup(this)
        val modes = OverlayDisplayMode.entries
        modes.forEachIndexed { idx, mode ->
            modeGroup.addView(RadioButton(this).apply {
                id = 2000 + idx
                text = mode.displayName
                isChecked = mode == activeProfile.resolvedDisplayMode()
            })
        }
        container.addView(modeGroup)

        var selectedSeconds = activeProfile.resolvedAutoHideSeconds()
        val secLabel = TextView(this).apply {
            text = "\n自动隐藏倒计时：${selectedSeconds} 秒"
        }
        val secSeek = SeekBar(this).apply {
            max = 15
            progress = selectedSeconds.coerceIn(2, 15)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    selectedSeconds = p.coerceAtLeast(2)
                    secLabel.text = "\n自动隐藏倒计时：${selectedSeconds} 秒"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(secLabel)
        container.addView(secSeek)

        var selectedAlphaPct = (activeProfile.resolvedMiniBadgeAlpha() * 100).toInt()
        val alphaLabel = TextView(this).apply {
            text = "\n小图标/提示透明度：${selectedAlphaPct}%"
        }
        val alphaSeek = SeekBar(this).apply {
            max = 100
            progress = selectedAlphaPct.coerceIn(20, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    selectedAlphaPct = p.coerceAtLeast(20)
                    alphaLabel.text = "\n小图标/提示透明度：${selectedAlphaPct}%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(alphaLabel)
        container.addView(alphaSeek)

        container.addView(TextView(this).apply {
            text = "\n鼠标视角切换快捷键（视角模式 / 指针模式）"
            textSize = 14f
        })
        val toggleGroup = RadioGroup(this)
        val toggleOptions = InputKeyRegistry.mouseAimToggleOptions
        toggleOptions.forEachIndexed { idx, (code, label) ->
            toggleGroup.addView(RadioButton(this).apply {
                id = 3000 + idx
                text = label
                isChecked = code == activeProfile.resolvedMouseAimToggleKey()
            })
        }
        container.addView(toggleGroup)

        val scroll = ScrollView(this).apply { addView(container) }
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("手感调校与外观设置")
            .setView(scroll)
            .setPositiveButton("应用并保存") { _, _ ->
                val tuningIdx = (tuningGroup.checkedRadioButtonId - 4000).coerceIn(0, tunings.lastIndex)
                val styleIdx = (styleGroup.checkedRadioButtonId - 1000).coerceIn(0, styles.lastIndex)
                val modeIdx = (modeGroup.checkedRadioButtonId - 2000).coerceIn(0, modes.lastIndex)
                val toggleIdx = (toggleGroup.checkedRadioButtonId - 3000).coerceIn(0, toggleOptions.lastIndex)
                activeProfile.tuningPreset = tunings[tuningIdx]
                activeProfile.iconStyle = styles[styleIdx]
                activeProfile.displayMode = modes[modeIdx]
                activeProfile.autoHideSeconds = selectedSeconds
                activeProfile.miniBadgeAlpha = selectedAlphaPct / 100f
                activeProfile.mouseAimToggleKeyCode = toggleOptions[toggleIdx].first
                repository.saveProfile(activeProfile)
                syncConfigToShizuku()
                applyProfileToCanvas()
            }
            .setNegativeButton("取消", null)
            .create()

        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun showNodeConfigDialog(node: MappingNode) {
        val style = activeProfile.resolvedIconStyle()
        val builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        when (node.type) {
            MappingType.BUTTON -> {
                val keys = GamepadKey.bindableKeys()
                val labels = keys.map { k ->
                    val styled = style.labelFor(k)
                    if (styled == k.label) styled else "$styled  (标准 ${k.label})"
                }.toTypedArray()
                val currentCode = node.resolvedKeyCode()
                val checked = keys.indexOfFirst { it.evdevCode == currentCode }
                val currentLabel = InputKeyRegistry.labelFor(currentCode, style)

                builder.setTitle("当前按键：$currentLabel")
                    .setSingleChoiceItems(labels, checked) { dialog, which ->
                        val chosen = keys[which]
                        val updated = node.copy(key = chosen, keyCode = chosen.evdevCode)
                        replaceNode(updated)
                        dialog.dismiss()
                    }
                    .setPositiveButton("直录实体键(手柄/键盘/鼠标)") { _, _ ->
                        showLiveKeyRecordDialog(node)
                    }
                    .setNegativeButton("删除节点") { _, _ ->
                        activeProfile.nodes.removeAll { it.id == node.id }
                        repository.saveProfile(activeProfile)
                        syncConfigToShizuku()
                        canvasView?.invalidate()
                    }
                    .setNeutralButton("取消", null)
            }
            MappingType.LEFT_STICK -> {
                val container = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(48, 24, 48, 16)
                }

                val radiusLabel = TextView(this).apply {
                    text = "轮盘半径：${(node.normRadius * 100).toInt()}%"
                }
                val radiusSeek = SeekBar(this).apply {
                    max = 35
                    progress = (node.normRadius * 100).toInt().coerceIn(8, 35)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(8)
                            node.normRadius = clamped / 100f
                            radiusLabel.text = "轮盘半径：$clamped%"
                            canvasView?.invalidate()
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(radiusLabel)
                container.addView(radiusSeek)

                val dzLabel = TextView(this).apply {
                    text = "\n自定义死区（切到「手动自定义」生效）：${(node.deadzone * 100).toInt()}%"
                }
                val dzSeek = SeekBar(this).apply {
                    max = 30
                    progress = (node.deadzone * 100).toInt().coerceIn(3, 30)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(3)
                            node.deadzone = clamped / 100f
                            dzLabel.text = "\n自定义死区（切到「手动自定义」生效）：$clamped%"
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(dzLabel)
                container.addView(dzSeek)

                val wasdCheck = CheckBox(this).apply {
                    text = "同时启用键盘 WASD 控制此轮盘"
                    isChecked = node.enableWasd
                    setOnCheckedChangeListener { _, checked -> node.enableWasd = checked }
                }
                container.addView(wasdCheck)

                val walkLabel = TextView(this).apply {
                    text = "\n按住 Alt 慢走推杆幅度：${(node.resolvedWalkScale() * 100).toInt()}%"
                }
                val walkSeek = SeekBar(this).apply {
                    max = 80
                    progress = (node.resolvedWalkScale() * 100).toInt().coerceIn(20, 80)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(20)
                            node.walkScale = clamped / 100f
                            walkLabel.text = "\n按住 Alt 慢走推杆幅度：$clamped%"
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(walkLabel)
                container.addView(walkSeek)

                val sprintLabel = TextView(this).apply {
                    text = "\n按住 Shift 疾跑推杆幅度：${(node.resolvedSprintScale() * 100).toInt()}%"
                }
                val sprintSeek = SeekBar(this).apply {
                    max = 150
                    progress = (node.resolvedSprintScale() * 100).toInt().coerceIn(100, 150)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(100)
                            node.sprintScale = clamped / 100f
                            sprintLabel.text = "\n按住 Shift 疾跑推杆幅度：$clamped%"
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(sprintLabel)
                container.addView(sprintSeek)

                val scroll = ScrollView(this).apply { addView(container) }
                builder.setTitle("左摇杆 / 键盘 WASD 设置")
                    .setView(scroll)
                    .setPositiveButton("保存") { _, _ ->
                        repository.saveProfile(activeProfile)
                        syncConfigToShizuku()
                        canvasView?.invalidate()
                    }
                    .setNegativeButton("删除节点") { _, _ ->
                        activeProfile.nodes.removeAll { it.id == node.id }
                        repository.saveProfile(activeProfile)
                        syncConfigToShizuku()
                        canvasView?.invalidate()
                    }
            }
            MappingType.RIGHT_STICK_CAMERA -> {
                val container = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(48, 24, 48, 16)
                }

                val radiusLabel = TextView(this).apply {
                    text = "视角滑动安全半径：${(node.normRadius * 100).toInt()}%"
                }
                val radiusSeek = SeekBar(this).apply {
                    max = 35
                    progress = (node.normRadius * 100).toInt().coerceIn(8, 35)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(8)
                            node.normRadius = clamped / 100f
                            radiusLabel.text = "视角滑动安全半径：$clamped%"
                            canvasView?.invalidate()
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(radiusLabel)
                container.addView(radiusSeek)

                val sensLabel = TextView(this).apply {
                    text = "\n手柄右摇杆灵敏度：${node.sensitivity.toInt()}"
                }
                val sensSeek = SeekBar(this).apply {
                    max = 80
                    progress = node.sensitivity.toInt().coerceIn(5, 80)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(5)
                            node.sensitivity = clamped.toFloat()
                            sensLabel.text = "\n手柄右摇杆灵敏度：$clamped"
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(sensLabel)
                container.addView(sensSeek)

                val gammaVal = (node.resolvedCurveGamma() * 10).toInt()
                val gammaLabel = TextView(this).apply {
                    text = "\n自定义视角曲线 Expo（越大微调越稳）：${gammaVal / 10f}"
                }
                val gammaSeek = SeekBar(this).apply {
                    max = 26
                    progress = gammaVal.coerceIn(10, 26)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(10)
                            node.curveGamma = clamped / 10f
                            gammaLabel.text = "\n自定义视角曲线 Expo（越大微调越稳）：${clamped / 10f}"
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(gammaLabel)
                container.addView(gammaSeek)

                val smoothPct = (node.resolvedSmoothingAlpha() * 100).toInt()
                val smoothLabel = TextView(this).apply {
                    text = "\n自定义跟手度/防抖（小鸡推荐72%，小米蓝牙推荐42%）：$smoothPct%"
                }
                val smoothSeek = SeekBar(this).apply {
                    max = 100
                    progress = smoothPct.coerceIn(25, 100)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(25)
                            node.smoothingAlpha = clamped / 100f
                            smoothLabel.text = "\n自定义跟手度/防抖（小鸡推荐72%，小米蓝牙推荐42%）：$clamped%"
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(smoothLabel)
                container.addView(smoothSeek)

                val mouseSensPct = (node.resolvedMouseSensitivity() * 10).toInt()
                val mouseSensLabel = TextView(this).apply {
                    text = "\n鼠标视角灵敏度：${mouseSensPct / 10f}x"
                }
                val mouseSensSeek = SeekBar(this).apply {
                    max = 40
                    progress = mouseSensPct.coerceIn(2, 40)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(2)
                            node.mouseSensitivity = clamped / 10f
                            mouseSensLabel.text = "\n鼠标视角灵敏度：${clamped / 10f}x"
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(mouseSensLabel)
                container.addView(mouseSensSeek)

                val invertCheck = CheckBox(this).apply {
                    text = "反转 Y 轴视角"
                    isChecked = node.invertY
                    setOnCheckedChangeListener { _, checked -> node.invertY = checked }
                }
                container.addView(invertCheck)

                val scroll = ScrollView(this).apply { addView(container) }
                builder.setTitle("右摇杆 / 鼠标视角设置")
                    .setView(scroll)
                    .setPositiveButton("保存") { _, _ ->
                        repository.saveProfile(activeProfile)
                        syncConfigToShizuku()
                    }
                    .setNegativeButton("删除节点") { _, _ ->
                        activeProfile.nodes.removeAll { it.id == node.id }
                        repository.saveProfile(activeProfile)
                        syncConfigToShizuku()
                        canvasView?.invalidate()
                    }
            }
        }

        val dialog = builder.create()
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun showLiveKeyRecordDialog(node: MappingNode) {
        val injector = ShizukuBridge.injector
        if (injector == null) {
            Toast.makeText(this, "Shizuku 注入服务未连接", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            injector.startKeyRecord()
        } catch (_: Throwable) {
            return
        }

        var active = true
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("等待按键输入...")
            .setMessage("请直接按下手柄、外接键盘或鼠标上的任意按键进行绑定")
            .setNegativeButton("取消") { _, _ -> active = false }
            .setOnDismissListener { active = false }
            .create()

        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()

        val poller = object : Runnable {
            override fun run() {
                if (!active) return
                val code = try { injector.pollRecordedKey() } catch (_: Throwable) { 0 }
                if (code != 0) {
                    active = false
                    val gp = GamepadKey.fromEvdevCode(code) ?: GamepadKey.NONE
                    val updated = node.copy(key = gp, keyCode = code)
                    replaceNode(updated)
                    val label = InputKeyRegistry.labelFor(code, activeProfile.resolvedIconStyle())
                    Toast.makeText(this@MapperOverlayService, "已绑定按键：$label", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                } else {
                    mainHandler.postDelayed(this, 80L)
                }
            }
        }
        mainHandler.postDelayed(poller, 80L)
    }

    private fun replaceNode(updated: MappingNode) {
        val idx = activeProfile.nodes.indexOfFirst { it.id == updated.id }
        if (idx >= 0) {
            activeProfile.nodes[idx] = updated
        }
        repository.saveProfile(activeProfile)
        syncConfigToShizuku()
        canvasView?.invalidate()
    }

    private fun showTargetDisplayDialog() {
        val options = DisplayTargetHelper.listDisplayOptions(this)
        val labels = options.map { it.label }.toTypedArray()
        val currentCfg = activeProfile.resolvedTargetDisplayId()
        val checkedIdx = options.indexOfFirst { it.displayId == currentCfg }.coerceAtLeast(0)
        var chosenIdx = checkedIdx

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("选择触控注入目标屏幕（当前活跃 ID:$activeDisplayId）")
            .setSingleChoiceItems(labels, checkedIdx) { _, which ->
                chosenIdx = which
            }
            .setPositiveButton("切换并应用") { _, _ ->
                val selected = options[chosenIdx]
                activeProfile.targetDisplayId = selected.displayId
                repository.saveProfile(activeProfile)
                reattachOverlaysForCurrentTarget()
                Toast.makeText(this, "已切换：${selected.label}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun showInputDiagnosticsDialog() {
        val injector = ShizukuBridge.injector
        if (injector == null) {
            Toast.makeText(this, "Shizuku 注入服务未连接", Toast.LENGTH_SHORT).show()
            return
        }
        val tv = TextView(this).apply {
            setPadding(48, 32, 48, 24)
            textSize = 13f
            setTextColor(Color.WHITE)
            text = "请按下任意手柄 / 键盘按键查看键码与注入坐标..."
        }
        var active = true
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("按键与坐标诊断")
            .setView(tv)
            .setNegativeButton("关闭") { _, _ -> active = false }
            .setOnDismissListener { active = false }
            .create()
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()

        val poller = object : Runnable {
            override fun run() {
                if (!active) return
                val info = try {
                    injector.getLastInputDebugInfo()
                } catch (t: Throwable) {
                    "读取诊断信息失败：${t.message}"
                }
                val devices = try {
                    injector.listInputDevices()
                } catch (_: Throwable) {
                    ""
                }
                val (dispId, realW, realH) = getTargetDisplayAndSize()
                val view = canvasView
                val loc = IntArray(2)
                val vpText = if (overlayAttachedToTarget && view != null && view.width > 0 && view.height > 0) {
                    view.getLocationOnScreen(loc)
                    "(${loc[0]},${loc[1]}) ${view.width}×${view.height}"
                } else {
                    "(0,0) ${realW}×${realH}"
                }
                tv.text = buildString {
                    append(info)
                    append("\n\n目标屏幕 ID:$dispId 物理=${realW}×${realH}")
                    append("\n悬浮层视口=$vpText")
                    if (devices.isNotBlank()) {
                        append("\n\n已识别输入设备：\n$devices")
                    }
                }
                mainHandler.postDelayed(this, 150L)
            }
        }
        mainHandler.post(poller)
    }

    private fun getTargetDisplayAndSize(): Triple<Int, Int, Int> {
        val targetDisplay = DisplayTargetHelper.resolveTargetDisplay(this, activeProfile.resolvedTargetDisplayId())
        activeDisplayId = targetDisplay.displayId
        val (w, h) = DisplayTargetHelper.getDisplayDimensions(this, targetDisplay)
        return Triple(targetDisplay.displayId, w, h)
    }

    private fun syncViewportToShizuku(realW: Int, realH: Int) {
        val injector = ShizukuBridge.injector ?: return
        val view = canvasView
        try {
            if (overlayAttachedToTarget && view != null && view.width > 0 && view.height > 0) {
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                injector.updateViewport(loc[0], loc[1], view.width, view.height)
            } else {
                injector.updateViewport(0, 0, realW, realH)
            }
        } catch (_: Throwable) {
        }
    }

    private fun startShizukuCapture() {
        val injector = ShizukuBridge.injector
        if (injector == null) {
            Toast.makeText(this, "Shizuku 注入服务未连接，请先授权", Toast.LENGTH_LONG).show()
            return
        }
        val (dispId, w, h) = getTargetDisplayAndSize()
        val json = repository.toJson(activeProfile)
        try {
            val ok = injector.startCapture(json, w, h, dispId)
            if (ok) {
                syncViewportToShizuku(w, h)
            }
            val dispHint = if (dispId == Display.DEFAULT_DISPLAY) "主屏" else "副屏 ID:$dispId"
            Toast.makeText(
                this,
                if (ok) "120Hz 映射已启动 → $dispHint (${w}×${h})" else "启动失败，请检查 Shizuku 状态",
                Toast.LENGTH_SHORT
            ).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "启动失败：${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun syncConfigToShizuku() {
        val injector = ShizukuBridge.injector ?: return
        val (dispId, w, h) = getTargetDisplayAndSize()
        try {
            injector.updateConfig(repository.toJson(activeProfile), w, h, dispId)
            syncViewportToShizuku(w, h)
        } catch (_: Throwable) {
        }
    }

    private fun removeOverlayViews() {
        hideEditorToolbar()
        canvasView?.let { try { windowManager.removeView(it) } catch (_: Throwable) {} }
        floatingBubble?.let { try { windowManager.removeView(it) } catch (_: Throwable) {} }
        canvasView = null
        floatingBubble = null
    }

    companion object {
        private const val NOTIF_ID = 1001
        const val ACTION_STOP = "com.touchpadmapper.action.STOP"
    }
}
