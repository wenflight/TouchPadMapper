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
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.touchpadmapper.R
import com.touchpadmapper.data.ProfileRepository
import com.touchpadmapper.model.GamepadKey
import com.touchpadmapper.model.MappingNode
import com.touchpadmapper.model.MappingProfile
import com.touchpadmapper.model.MappingType
import com.touchpadmapper.overlay.OverlayEditorView
import com.touchpadmapper.shizuku.ShizukuBridge
import com.touchpadmapper.ui.MainActivity
import kotlin.math.abs

class MapperOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var repository: ProfileRepository
    private lateinit var activeProfile: MappingProfile

    private var canvasView: OverlayEditorView? = null
    private var canvasParams: WindowManager.LayoutParams? = null

    private var toolbarView: LinearLayout? = null
    private var floatingBubble: TextView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var isEditMode = false
    private var showHintsInPlayMode = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        repository = ProfileRepository(this)
        activeProfile = repository.getActiveProfile()

        startForeground(NOTIF_ID, buildNotification())
        setupOverlayCanvas()
        setupFloatingBubble()
        startShizukuCapture()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        activeProfile = repository.getActiveProfile()
        canvasView?.nodes = activeProfile.nodes
        canvasView?.invalidate()
        syncConfigToShizuku()
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Re-sync screen dimensions when rotating between portrait and landscape
        syncConfigToShizuku()
        canvasView?.invalidate()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            ShizukuBridge.injector?.stopCapture()
        } catch (_: Throwable) {
        }
        removeOverlayViews()
    }

    private fun buildNotification(): Notification {
        val channelId = "touchpad_mapper_channel"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                channelId,
                "手柄触控映射服务",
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
            .setContentTitle("手柄映射运行中")
            .setContentText("当前配置：${activeProfile.name}")
            .setContentIntent(openIntent)
            .addAction(0, "停止", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun setupOverlayCanvas() {
        val view = OverlayEditorView(
            context = this,
            onNodeTapped = { node -> showNodeConfigDialog(node) },
            onNodesMoved = {
                repository.saveProfile(activeProfile)
                syncConfigToShizuku()
            }
        )
        view.nodes = activeProfile.nodes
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
        )
        canvasView = view
        canvasParams = params
        windowManager.addView(view, params)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupFloatingBubble() {
        val bubble = TextView(this).apply {
            text = "🎮"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(190, 30, 41, 59))
                setStroke(3, Color.argb(220, 56, 189, 248))
            }
        }
        val sizePx = (48 * resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 160
        }

        var initX = 0
        var initY = 0
        var downRawX = 0f
        var downRawY = 0f
        var dragging = false

        bubble.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) dragging = true
                    params.x = initX + dx
                    params.y = initY + dy
                    windowManager.updateViewLayout(bubble, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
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

    private fun toggleEditMode() {
        isEditMode = !isEditMode
        val view = canvasView ?: return
        val params = canvasParams ?: return

        view.editMode = isEditMode
        view.visibility = if (isEditMode || showHintsInPlayMode) View.VISIBLE else View.GONE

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
            showEditorToolbar()
        } else {
            hideEditorToolbar()
            repository.saveProfile(activeProfile)
            syncConfigToShizuku()
        }
    }

    private fun showEditorToolbar() {
        if (toolbarView != null) return
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 10, 16, 10)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(Color.argb(220, 15, 23, 42))
            }
        }

        fun addBarButton(label: String, onClick: () -> Unit) {
            val btn = Button(this).apply {
                text = label
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(18, 8, 18, 8)
                minWidth = 0
                minimumWidth = 0
                setOnClickListener { onClick() }
            }
            bar.addView(btn)
        }

        addBarButton("+按键") {
            activeProfile.nodes.add(
                MappingNode(type = MappingType.BUTTON, key = GamepadKey.A, normX = 0.5f, normY = 0.5f)
            )
            canvasView?.invalidate()
        }
        addBarButton("+左摇杆") {
            if (activeProfile.nodes.none { it.type == MappingType.LEFT_STICK }) {
                activeProfile.nodes.add(
                    MappingNode(type = MappingType.LEFT_STICK, normX = 0.2f, normY = 0.7f)
                )
                canvasView?.invalidate()
            } else {
                Toast.makeText(this, "已存在左摇杆节点", Toast.LENGTH_SHORT).show()
            }
        }
        addBarButton("+右视角") {
            if (activeProfile.nodes.none { it.type == MappingType.RIGHT_STICK_CAMERA }) {
                activeProfile.nodes.add(
                    MappingNode(type = MappingType.RIGHT_STICK_CAMERA, normX = 0.65f, normY = 0.45f)
                )
                canvasView?.invalidate()
            } else {
                Toast.makeText(this, "已存在右视角节点", Toast.LENGTH_SHORT).show()
            }
        }
        addBarButton(if (showHintsInPlayMode) "隐藏提示" else "显示提示") {
            showHintsInPlayMode = !showHintsInPlayMode
            Toast.makeText(
                this,
                if (showHintsInPlayMode) "游玩时显示半透明提示" else "游玩时完全隐藏键位",
                Toast.LENGTH_SHORT
            ).show()
        }
        addBarButton("完成") {
            toggleEditMode()
        }
        addBarButton("关闭") {
            stopSelf()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 32
        }
        toolbarView = bar
        windowManager.addView(bar, params)
    }

    private fun hideEditorToolbar() {
        toolbarView?.let {
            try { windowManager.removeView(it) } catch (_: Throwable) {}
        }
        toolbarView = null
    }

    private fun showNodeConfigDialog(node: MappingNode) {
        val builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        when (node.type) {
            MappingType.BUTTON -> {
                val keys = GamepadKey.bindableKeys()
                val labels = keys.map { it.label }.toTypedArray()
                val checked = keys.indexOf(node.key).coerceAtLeast(0)
                builder.setTitle("选择绑定的手柄按键")
                    .setSingleChoiceItems(labels, checked) { dialog, which ->
                        val updated = node.copy(key = keys[which])
                        val idx = activeProfile.nodes.indexOfFirst { it.id == node.id }
                        if (idx >= 0) activeProfile.nodes[idx] = updated
                        repository.saveProfile(activeProfile)
                        syncConfigToShizuku()
                        canvasView?.invalidate()
                        dialog.dismiss()
                    }
                    .setNegativeButton("删除节点") { _, _ ->
                        activeProfile.nodes.removeAll { it.id == node.id }
                        repository.saveProfile(activeProfile)
                        syncConfigToShizuku()
                        canvasView?.invalidate()
                    }
                    .setNeutralButton("取消", null)
            }
            MappingType.LEFT_STICK, MappingType.RIGHT_STICK_CAMERA -> {
                val container = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(48, 28, 48, 16)
                }

                val radiusLabel = TextView(this).apply {
                    text = "轮盘/滑动半径：${(node.normRadius * 100).toInt()}%"
                }
                val radiusSeek = SeekBar(this).apply {
                    max = 35
                    progress = (node.normRadius * 100).toInt().coerceIn(8, 35)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            val clamped = p.coerceAtLeast(8)
                            node.normRadius = clamped / 100f
                            radiusLabel.text = "轮盘/滑动半径：$clamped%"
                            canvasView?.invalidate()
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                container.addView(radiusLabel)
                container.addView(radiusSeek)

                if (node.type == MappingType.RIGHT_STICK_CAMERA) {
                    val sensLabel = TextView(this).apply {
                        text = "视角灵敏度：${node.sensitivity.toInt()}"
                    }
                    val sensSeek = SeekBar(this).apply {
                        max = 80
                        progress = node.sensitivity.toInt().coerceIn(5, 80)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                                val clamped = p.coerceAtLeast(5)
                                node.sensitivity = clamped.toFloat()
                                sensLabel.text = "视角灵敏度：$clamped"
                            }
                            override fun onStartTrackingTouch(sb: SeekBar?) {}
                            override fun onStopTrackingTouch(sb: SeekBar?) {}
                        })
                    }
                    container.addView(sensLabel)
                    container.addView(sensSeek)
                }

                builder.setTitle(
                    if (node.type == MappingType.LEFT_STICK) "左摇杆轮盘设置" else "右摇杆视角设置"
                )
                    .setView(container)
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

    private fun getScreenDimensions(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            @Suppress("DEPRECATION")
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun startShizukuCapture() {
        val injector = ShizukuBridge.injector
        if (injector == null) {
            Toast.makeText(this, "Shizuku 注入服务未连接，请先授权", Toast.LENGTH_LONG).show()
            return
        }
        val (w, h) = getScreenDimensions()
        val json = repository.toJson(activeProfile)
        try {
            val ok = injector.startCapture(json, w, h)
            Toast.makeText(
                this,
                if (ok) "手柄映射已启动，点击悬浮球可编辑键位" else "未检测到物理手柄，连接后请重启服务",
                Toast.LENGTH_SHORT
            ).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "启动失败：${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun syncConfigToShizuku() {
        val injector = ShizukuBridge.injector ?: return
        val (w, h) = getScreenDimensions()
        try {
            injector.updateConfig(repository.toJson(activeProfile), w, h)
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
