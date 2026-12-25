package com.touchpadmapper.ui

import android.Manifest
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.touchpadmapper.data.ProfileRepository
import com.touchpadmapper.databinding.ActivityMainBinding
import com.touchpadmapper.model.ControllerTuningPreset
import com.touchpadmapper.model.IconStyle
import com.touchpadmapper.model.MappingProfile
import com.touchpadmapper.model.OverlayDisplayMode
import com.touchpadmapper.service.DisplayOption
import com.touchpadmapper.service.DisplayTargetHelper
import com.touchpadmapper.service.MapperOverlayService
import com.touchpadmapper.shizuku.ShizukuBridge
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repository: ProfileRepository
    private var profiles: MutableList<MappingProfile> = mutableListOf()
    private var displayOptions: List<DisplayOption> = emptyList()
    private var suppressSpinnerCallbacks = false
    private lateinit var displayManager: DisplayManager

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = runOnUiThread { refreshDisplaySpinner() }
        override fun onDisplayRemoved(displayId: Int) = runOnUiThread { refreshDisplaySpinner() }
        override fun onDisplayChanged(displayId: Int) = runOnUiThread { refreshDisplaySpinner() }
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            ShizukuBridge.bind(this)
        }
        refreshStatus()
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        if (ShizukuBridge.isShizukuReady()) {
            ShizukuBridge.bind(this)
        }
        runOnUiThread { refreshStatus() }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { refreshStatus() }
    }

    private val connectionListener: (Boolean) -> Unit = {
        runOnUiThread { refreshStatus() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = ProfileRepository(this)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        displayManager.registerDisplayListener(displayListener, null)
        requestNotificationPermissionIfNeeded()

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        ShizukuBridge.addConnectionListener(connectionListener)

        setupAppearanceSpinners()
        setupButtons()
        refreshProfilesUi()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (ShizukuBridge.isShizukuReady()) {
            ShizukuBridge.bind(this)
        }
        refreshStatus()
        refreshProfilesUi()
    }

    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        try { displayManager.unregisterDisplayListener(displayListener) } catch (_: Throwable) {}
        ShizukuBridge.removeConnectionListener(connectionListener)
    }

    private fun setupAppearanceSpinners() {
        binding.spinnerTuningPreset.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            ControllerTuningPreset.entries.map { it.displayName }
        )
        binding.spinnerIconStyle.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            IconStyle.entries.map { it.displayName }
        )
        binding.spinnerDisplayMode.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            OverlayDisplayMode.entries.map { it.displayName }
        )

        binding.spinnerProfiles.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerCallbacks || position !in profiles.indices) return
                repository.setActiveProfileId(profiles[position].id)
                refreshDisplaySpinner()
        syncAppearanceUiFromActive()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.spinnerTargetDisplay.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerCallbacks || position !in displayOptions.indices) return
                val active = repository.getActiveProfile()
                active.targetDisplayId = displayOptions[position].displayId
                repository.saveProfile(active)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.spinnerTuningPreset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerCallbacks) return
                val active = repository.getActiveProfile()
                active.tuningPreset = ControllerTuningPreset.entries[position]
                repository.saveProfile(active)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.spinnerIconStyle.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerCallbacks) return
                val active = repository.getActiveProfile()
                active.iconStyle = IconStyle.entries[position]
                repository.saveProfile(active)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.spinnerDisplayMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerCallbacks) return
                val active = repository.getActiveProfile()
                active.displayMode = OverlayDisplayMode.entries[position]
                repository.saveProfile(active)
                updateAutoHideVisibility(active.resolvedDisplayMode())
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.seekAutoHideSeconds.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val sec = progress.coerceAtLeast(2)
                binding.tvAutoHideSeconds.text = "自动隐藏倒计时：${sec} 秒"
                if (fromUser) {
                    val active = repository.getActiveProfile()
                    active.autoHideSeconds = sec
                    repository.saveProfile(active)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun setupButtons() {
        binding.btnRequestShizuku.setOnClickListener {
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, "未检测到运行中的 Shizuku，请先启动 Shizuku", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                ShizukuBridge.bind(this)
                Toast.makeText(this, "Shizuku 已授权", Toast.LENGTH_SHORT).show()
            } else {
                Shizuku.requestPermission(REQ_SHIZUKU)
            }
        }

        binding.btnRequestOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                Toast.makeText(this, "悬浮窗权限已授予", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnRefreshDisplays.setOnClickListener {
            refreshDisplaySpinner()
            Toast.makeText(this, "已刷新屏幕列表（共 ${displayOptions.size - 1} 块屏幕）", Toast.LENGTH_SHORT).show()
        }

        binding.btnDetectGamepad.setOnClickListener {
            val injector = ShizukuBridge.injector
            if (injector == null) {
                Toast.makeText(this, "请先授权并连接 Shizuku 服务", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            try {
                binding.tvGamepadStatus.text = injector.listInputDevices()
            } catch (t: Throwable) {
                binding.tvGamepadStatus.text = "检测失败：${t.message}"
            }
        }

        binding.btnNewProfile.setOnClickListener {
            val items = arrayOf("3D 手柄动作预设", "3D 键鼠动作预设（WASD + 鼠标视角）")
            AlertDialog.Builder(this)
                .setTitle("选择新配置模板")
                .setItems(items) { _, which ->
                    val input = EditText(this).apply {
                        hint = if (which == 0) "例如：原神（小鸡/小米手柄）" else "例如：原神（键鼠）"
                    }
                    AlertDialog.Builder(this)
                        .setTitle("输入配置名称")
                        .setView(input)
                        .setPositiveButton("创建") { _, _ ->
                            val fallback = if (which == 0) "手柄配置 ${profiles.size + 1}" else "键鼠配置 ${profiles.size + 1}"
                            val name = input.text.toString().trim().ifEmpty { fallback }
                            val profile = if (which == 0) {
                                MappingProfile.createDefault3DActionPreset(name)
                            } else {
                                MappingProfile.createDefaultKeyboardMousePreset(name)
                            }
                            repository.saveProfile(profile)
                            repository.setActiveProfileId(profile.id)
                            refreshProfilesUi()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
                .show()
        }

        binding.btnStartOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (ShizukuBridge.injector == null) {
                Toast.makeText(this, "请先授权 Shizuku 并等待服务连接", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val selectedPos = binding.spinnerProfiles.selectedItemPosition
            if (selectedPos in profiles.indices) {
                repository.setActiveProfileId(profiles[selectedPos].id)
            }
            val intent = Intent(this, MapperOverlayService::class.java)
            ContextCompat.startForegroundService(this, intent)
        }

        binding.btnStopOverlay.setOnClickListener {
            stopService(Intent(this, MapperOverlayService::class.java))
            Toast.makeText(this, "已停止映射悬浮窗", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshStatus() {
        val shizukuRunning = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        val shizukuGranted = ShizukuBridge.isShizukuReady()
        val serviceConnected = ShizukuBridge.injector != null
        val overlayGranted = Settings.canDrawOverlays(this)

        binding.tvShizukuStatus.text = when {
            serviceConnected -> "Shizuku 状态：已授权并连接 120Hz 注入服务"
            shizukuGranted -> "Shizuku 状态：已授权，正在连接服务..."
            shizukuRunning -> "Shizuku 状态：运行中，待授权"
            else -> "Shizuku 状态：未运行（请先启动 Shizuku）"
        }

        binding.tvOverlayStatus.text = if (overlayGranted) {
            "悬浮窗权限：已授予"
        } else {
            "悬浮窗权限：未授予"
        }

        if (serviceConnected) {
            try {
                binding.tvGamepadStatus.text = ShizukuBridge.injector?.listInputDevices()
                    ?: "未检测到外设"
            } catch (_: Throwable) {
            }
        }
    }

    private fun refreshProfilesUi() {
        suppressSpinnerCallbacks = true
        profiles = repository.loadProfiles()
        val active = repository.getActiveProfile()
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            profiles.map { "${it.name} (${it.nodes.size}个键位)" }
        )
        binding.spinnerProfiles.adapter = adapter
        val idx = profiles.indexOfFirst { it.id == active.id }.coerceAtLeast(0)
        binding.spinnerProfiles.setSelection(idx)
        suppressSpinnerCallbacks = false
        refreshDisplaySpinner()
        syncAppearanceUiFromActive()
    }

    private fun refreshDisplaySpinner() {
        suppressSpinnerCallbacks = true
        displayOptions = DisplayTargetHelper.listDisplayOptions(this)
        binding.spinnerTargetDisplay.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            displayOptions.map { it.label }
        )
        val active = repository.getActiveProfile()
        val idx = displayOptions.indexOfFirst { it.displayId == active.resolvedTargetDisplayId() }.coerceAtLeast(0)
        binding.spinnerTargetDisplay.setSelection(idx)
        suppressSpinnerCallbacks = false
    }

    private fun syncAppearanceUiFromActive() {
        suppressSpinnerCallbacks = true
        val active = repository.getActiveProfile()
        val dispIdx = displayOptions.indexOfFirst { it.displayId == active.resolvedTargetDisplayId() }
        if (dispIdx >= 0) {
            binding.spinnerTargetDisplay.setSelection(dispIdx)
        }
        binding.spinnerTuningPreset.setSelection(active.resolvedTuningPreset().ordinal)
        binding.spinnerIconStyle.setSelection(active.resolvedIconStyle().ordinal)
        binding.spinnerDisplayMode.setSelection(active.resolvedDisplayMode().ordinal)
        val sec = active.resolvedAutoHideSeconds()
        binding.seekAutoHideSeconds.progress = sec
        binding.tvAutoHideSeconds.text = "自动隐藏倒计时：${sec} 秒"
        updateAutoHideVisibility(active.resolvedDisplayMode())
        suppressSpinnerCallbacks = false
    }

    private fun updateAutoHideVisibility(mode: OverlayDisplayMode) {
        val show = mode == OverlayDisplayMode.AUTO_HIDE
        binding.tvAutoHideSeconds.visibility = if (show) View.VISIBLE else View.GONE
        binding.seekAutoHideSeconds.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_NOTIF
                )
            }
        }
    }

    companion object {
        private const val REQ_SHIZUKU = 100
        private const val REQ_NOTIF = 101
    }
}
