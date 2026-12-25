package com.touchpadmapper.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.touchpadmapper.R
import com.touchpadmapper.data.ProfileRepository
import com.touchpadmapper.databinding.ActivityMainBinding
import com.touchpadmapper.model.ControllerTuningPreset
import com.touchpadmapper.model.GameEntry
import com.touchpadmapper.model.IconStyle
import com.touchpadmapper.model.MappingProfile
import com.touchpadmapper.model.OverlayDisplayMode
import com.touchpadmapper.service.DeviceContext
import com.touchpadmapper.service.DeviceContextHelper
import com.touchpadmapper.service.DisplayOption
import com.touchpadmapper.service.DisplayTargetHelper
import com.touchpadmapper.service.LaunchableApp
import com.touchpadmapper.service.MapperOverlayService
import com.touchpadmapper.shizuku.ShizukuBridge
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var repository: ProfileRepository
    private var profiles: MutableList<MappingProfile> = mutableListOf()
    private var games: MutableList<GameEntry> = mutableListOf()
    private var displayOptions: List<DisplayOption> = emptyList()
    private var suppressSpinnerCallbacks = false
    private var lastRawInputDevicesText: String? = null
    private lateinit var displayManager: DisplayManager

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = runOnUiThread {
            refreshDisplaySpinner()
            refreshGamesUi()
        }
        override fun onDisplayRemoved(displayId: Int) = runOnUiThread {
            refreshDisplaySpinner()
            refreshGamesUi()
        }
        override fun onDisplayChanged(displayId: Int) = runOnUiThread {
            refreshDisplaySpinner()
            refreshGamesUi()
        }
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            ShizukuBridge.bind(this)
        }
        refreshStatus()
        refreshGamesUi()
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        if (ShizukuBridge.isShizukuReady()) {
            ShizukuBridge.bind(this)
        }
        runOnUiThread {
            refreshStatus()
            refreshGamesUi()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread {
            lastRawInputDevicesText = null
            refreshStatus()
            refreshGamesUi()
        }
    }

    private val connectionListener: (Boolean) -> Unit = {
        runOnUiThread {
            refreshStatus()
            refreshGamesUi()
        }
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
        refreshStatus()
        refreshProfilesUi()
        refreshGamesUi()
    }

    override fun onResume() {
        super.onResume()
        if (ShizukuBridge.isShizukuReady()) {
            ShizukuBridge.bind(this)
        }
        refreshStatus()
        refreshProfilesUi()
        refreshGamesUi()
    }

    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        try { displayManager.unregisterDisplayListener(displayListener) } catch (_: Throwable) {}
        ShizukuBridge.removeConnectionListener(connectionListener)
    }

    private fun currentDeviceContext(): DeviceContext {
        val active = repository.getActiveProfile()
        return DeviceContextHelper.detectCurrentContext(
            context = this,
            configuredDisplayId = active.resolvedTargetDisplayId(),
            rawInputDevicesText = lastRawInputDevicesText
        )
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
                refreshGamesUi()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.spinnerTargetDisplay.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSpinnerCallbacks || position !in displayOptions.indices) return
                val active = repository.getActiveProfile()
                active.targetDisplayId = displayOptions[position].displayId
                repository.saveProfile(active)
                refreshGamesUi()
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
            refreshGamesUi()
            Toast.makeText(this, "已刷新屏幕列表（共 ${(displayOptions.size - 1).coerceAtLeast(0)} 块屏幕）", Toast.LENGTH_SHORT).show()
        }

        binding.btnDetectGamepad.setOnClickListener {
            val injector = ShizukuBridge.injector
            if (injector == null) {
                Toast.makeText(this, "请先授权并连接 Shizuku 服务", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            try {
                val text = injector.listInputDevices()
                lastRawInputDevicesText = text
                val debugInfo = try { injector.getLastInputDebugInfo() } catch (_: Throwable) { "" }
                binding.tvGamepadStatus.text = if (debugInfo.isNotBlank() && debugInfo != "尚未收到按键事件") {
                    "$text\n$debugInfo"
                } else {
                    text
                }
                refreshGamesUi()
            } catch (t: Throwable) {
                binding.tvGamepadStatus.text = "检测失败：${t.message}"
            }
        }

        binding.btnAddGame.setOnClickListener {
            showAddGameDialog()
        }

        binding.btnNewProfile.setOnClickListener {
            showCreateProfileDialog(targetGame = null)
        }

        binding.btnCloneProfile.setOnClickListener {
            val active = repository.getActiveProfile()
            val input = EditText(this).apply {
                setText("${active.name} 副本")
                setSelection(text.length)
            }
            AlertDialog.Builder(this)
                .setTitle("复制当前配置")
                .setView(input)
                .setPositiveButton("复制") { _, _ ->
                    val name = input.text.toString().trim().ifEmpty { "${active.name} 副本" }
                    val copy = repository.cloneProfile(
                        source = active,
                        newName = name,
                        gamePackageName = active.gamePackageName
                    )
                    copy.gamePackageName?.let { pkg ->
                        repository.attachProfileToGame(pkg, copy.id)
                    }
                    repository.setActiveProfileId(copy.id)
                    refreshProfilesUi()
                    refreshGamesUi()
                    Toast.makeText(this, "已复制：$name", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        binding.btnBindCurrentDevice.setOnClickListener {
            val activeProfile = repository.getActiveProfile()
            showQuickBindProfileToGameDialog(activeProfile)
        }

        binding.btnDeleteProfile.setOnClickListener {
            if (profiles.size <= 1) {
                Toast.makeText(this, "至少需要保留 1 套配置", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val active = repository.getActiveProfile()
            AlertDialog.Builder(this)
                .setTitle("删除配置")
                .setMessage("确定要删除「${active.name}」吗？相关游戏的设备记忆引用也会一并清理。")
                .setPositiveButton("删除") { _, _ ->
                    repository.deleteProfile(active.id)
                    refreshProfilesUi()
                    refreshGamesUi()
                    Toast.makeText(this, "已删除配置", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null)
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

    // region Game Library & Device Memory UI

    private fun refreshGamesUi() {
        val ctx = currentDeviceContext()
        binding.tvCurrentEnvironment.text = "当前设备环境：${ctx.displayLabel}"

        games = repository.loadGames()
        binding.layoutGamesContainer.removeAllViews()
        binding.tvEmptyGames.visibility = if (games.isEmpty()) View.VISIBLE else View.GONE

        val allProfiles = repository.loadProfiles().associateBy { it.id }
        val inflater = LayoutInflater.from(this)
        val pm = packageManager

        for (game in games) {
            val itemView = inflater.inflate(R.layout.item_game_entry, binding.layoutGamesContainer, false)
            val ivIcon = itemView.findViewById<ImageView>(R.id.ivGameIcon)
            val tvName = itemView.findViewById<TextView>(R.id.tvGameName)
            val tvMeta = itemView.findViewById<TextView>(R.id.tvGameMeta)
            val tvBindings = itemView.findViewById<TextView>(R.id.tvDeviceBindings)
            val btnLaunch = itemView.findViewById<View>(R.id.btnLaunchGame)
            val btnManage = itemView.findViewById<View>(R.id.btnManageGame)

            try {
                ivIcon.setImageDrawable(pm.getApplicationIcon(game.packageName))
            } catch (_: Throwable) {
                ivIcon.setImageResource(R.mipmap.ic_launcher)
            }

            tvName.text = game.appName
            val gameProfiles = repository.getProfilesForGame(game)
            val resolved = repository.resolveBindingForGame(game, ctx.deviceKey, ctx.screenKey)
            val matchHint = if (resolved != null) {
                "当前匹配：${resolved.first.name}（${resolved.second}）"
            } else {
                "未绑定专属配置，启动时沿用当前选中配置"
            }
            tvMeta.text = "已关联 ${gameProfiles.size} 套配置 · $matchHint"

            val bindingLines = game.deviceBindings.mapNotNull { b ->
                val profileName = allProfiles[b.profileId]?.name ?: return@mapNotNull null
                "• ${b.deviceLabel} → $profileName"
            }
            if (bindingLines.isNotEmpty()) {
                tvBindings.visibility = View.VISIBLE
                tvBindings.text = bindingLines.joinToString("\n")
            } else {
                tvBindings.visibility = View.GONE
            }

            btnLaunch.setOnClickListener {
                launchGameWithMemory(game)
            }
            btnManage.setOnClickListener {
                showManageGameDialog(game)
            }

            binding.layoutGamesContainer.addView(itemView)
        }
    }

    private fun launchGameWithMemory(game: GameEntry) {
        val ctx = currentDeviceContext()
        val resolved = repository.resolveBindingForGame(game, ctx.deviceKey, ctx.screenKey)
        val profileToUse = resolved?.first ?: repository.getActiveProfile()

        // Remember launch state and active profile
        repository.setActiveProfileId(profileToUse.id)
        repository.setActiveGamePackage(game.packageName)
        game.lastLaunchedAt = System.currentTimeMillis()
        game.lastDeviceLabel = ctx.displayLabel
        repository.saveGame(game)

        // Refresh UI spinners so user sees the matched profile selected
        refreshProfilesUi()
        refreshGamesUi()

        val overlayReady = Settings.canDrawOverlays(this) && ShizukuBridge.injector != null
        if (overlayReady) {
            val serviceIntent = Intent(this, MapperOverlayService::class.java)
            ContextCompat.startForegroundService(this, serviceIntent)
        }

        val launched = DeviceContextHelper.launchGame(
            context = this,
            packageName = game.packageName,
            targetDisplayId = profileToUse.resolvedTargetDisplayId()
        )
        if (launched) {
            val msg = if (overlayReady) {
                "已启动 ${game.appName}，应用配置「${profileToUse.name}」"
            } else {
                "已启动 ${game.appName}（提示：未授权悬浮窗或 Shizuku，未开启映射）"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "无法启动 ${game.appName}，请检查应用是否已卸载", Toast.LENGTH_LONG).show()
        }
    }

    private fun showAddGameDialog() {
        val apps = DeviceContextHelper.listLaunchableApps(this)
        if (apps.isEmpty()) {
            Toast.makeText(this, "未获取到已安装应用列表", Toast.LENGTH_SHORT).show()
            return
        }
        val existingPkgs = repository.loadGames().map { it.packageName }.toSet()
        val filtered = apps.toMutableList()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }

        val searchBox = EditText(this).apply {
            hint = "搜索游戏名称或包名..."
            isSingleLine = true
        }
        val listView = ListView(this)
        val adapter = object : ArrayAdapter<LaunchableApp>(this, 0, filtered) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView ?: LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    val dp = resources.displayMetrics.density
                    setPadding((8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt())
                    addView(ImageView(context).apply {
                        id = android.R.id.icon
                        layoutParams = LinearLayout.LayoutParams((38 * dp).toInt(), (38 * dp).toInt()).apply {
                            marginEnd = (12 * dp).toInt()
                        }
                    })
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        addView(TextView(context).apply {
                            id = android.R.id.text1
                            textSize = 15f
                            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                        })
                        addView(TextView(context).apply {
                            id = android.R.id.text2
                            textSize = 11f
                            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                        })
                    })
                }
                val item = filtered[position]
                row.findViewById<ImageView>(android.R.id.icon).setImageDrawable(item.icon)
                val addedSuffix = if (item.packageName in existingPkgs) "（已添加）" else ""
                row.findViewById<TextView>(android.R.id.text1).text = "${item.appName}$addedSuffix"
                row.findViewById<TextView>(android.R.id.text2).text = item.packageName
                return row
            }
        }
        listView.adapter = adapter
        listView.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            (380 * resources.displayMetrics.density).toInt()
        )

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim()?.lowercase().orEmpty()
                filtered.clear()
                if (q.isEmpty()) {
                    filtered.addAll(apps)
                } else {
                    filtered.addAll(apps.filter {
                        it.appName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                    })
                }
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        container.addView(searchBox)
        container.addView(listView)

        val dialog = AlertDialog.Builder(this)
            .setTitle("添加游戏到游戏库")
            .setView(container)
            .setNegativeButton("取消", null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            val app = filtered[position]
            dialog.dismiss()
            if (app.packageName in existingPkgs) {
                Toast.makeText(this, "${app.appName} 已在游戏库中", Toast.LENGTH_SHORT).show()
                return@setOnItemClickListener
            }
            createGameEntryWithDefaultProfile(app)
        }

        dialog.show()
    }

    private fun createGameEntryWithDefaultProfile(app: LaunchableApp) {
        val ctx = currentDeviceContext()
        val choices = arrayOf(
            "复制当前选中配置作为该游戏专属配置（推荐）",
            "创建 3D 手柄动作预设",
            "创建 3D 键鼠动作预设",
            "暂不复制，稍后手动绑定现有配置"
        )
        AlertDialog.Builder(this)
            .setTitle("为「${app.appName}」初始化配置")
            .setItems(choices) { _, which ->
                val game = GameEntry(
                    packageName = app.packageName,
                    appName = app.appName
                )
                val initialProfile: MappingProfile? = when (which) {
                    0 -> repository.cloneProfile(
                        source = repository.getActiveProfile(),
                        newName = "${app.appName} - ${ctx.inputLabel}",
                        gamePackageName = app.packageName,
                        deviceTag = ctx.displayLabel
                    )
                    1 -> MappingProfile.createDefault3DActionPreset("${app.appName} - 手柄").apply {
                        gamePackageName = app.packageName
                        deviceTag = ctx.displayLabel
                        repository.saveProfile(this)
                    }
                    2 -> MappingProfile.createDefaultKeyboardMousePreset("${app.appName} - 键鼠").apply {
                        gamePackageName = app.packageName
                        deviceTag = ctx.displayLabel
                        repository.saveProfile(this)
                    }
                    else -> null
                }

                repository.saveGame(game)
                repository.setActiveGamePackage(game.packageName)
                if (initialProfile != null) {
                    repository.bindProfileToGameDevice(
                        packageName = game.packageName,
                        deviceKey = ctx.deviceKey,
                        deviceLabel = ctx.displayLabel,
                        screenKey = ctx.screenKey,
                        profileId = initialProfile.id
                    )
                    repository.setActiveProfileId(initialProfile.id)
                }
                refreshProfilesUi()
                refreshGamesUi()
                Toast.makeText(this, "已添加 ${app.appName}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showManageGameDialog(game: GameEntry) {
        val ctx = currentDeviceContext()
        val gameProfiles = repository.getProfilesForGame(game)
        val actions = arrayOf(
            "直接启动游戏（自动匹配当前设备记忆）",
            "为该游戏新建一套配置（记忆多套配置）",
            "绑定配置到设备记忆（当前：${ctx.displayLabel}）",
            "切换编辑该游戏的已有配置（当前 ${gameProfiles.size} 套）",
            "管理/清除已有设备记忆（${game.deviceBindings.size} 条）",
            "从游戏库移除该游戏"
        )
        AlertDialog.Builder(this)
            .setTitle(game.appName)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> launchGameWithMemory(game)
                    1 -> showCreateProfileDialog(targetGame = game)
                    2 -> showBindDeviceForGameDialog(game)
                    3 -> showSwitchProfileForGameDialog(game)
                    4 -> showManageBindingsDialog(game)
                    5 -> AlertDialog.Builder(this)
                        .setTitle("移除游戏")
                        .setMessage("确定从游戏库移除「${game.appName}」吗？（不会卸载游戏，也不会删除已创建的配置）")
                        .setPositiveButton("移除") { _, _ ->
                            repository.removeGame(game.packageName)
                            refreshProfilesUi()
                            refreshGamesUi()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showBindDeviceForGameDialog(game: GameEntry) {
        val ctx = currentDeviceContext()
        val slotOptions = DeviceContextHelper.buildDeviceSlotOptions(ctx)
        val slotLabels = slotOptions.mapIndexed { index, opt ->
            if (index == 0) "【当前】${opt.deviceLabel}" else opt.deviceLabel
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("选择要记忆的设备环境")
            .setItems(slotLabels) { _, slotIdx ->
                val chosenSlot = slotOptions[slotIdx]
                val allProfiles = repository.loadProfiles()
                val profileLabels = allProfiles.map { "${it.name} (${it.nodes.size}键)" }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("将哪套配置记忆到「${chosenSlot.deviceLabel}」？")
                    .setItems(profileLabels) { _, pIdx ->
                        val chosenProfile = allProfiles[pIdx]
                        repository.bindProfileToGameDevice(
                            packageName = game.packageName,
                            deviceKey = chosenSlot.deviceKey,
                            deviceLabel = chosenSlot.deviceLabel,
                            screenKey = chosenSlot.screenKey,
                            profileId = chosenProfile.id
                        )
                        repository.setActiveGamePackage(game.packageName)
                        repository.setActiveProfileId(chosenProfile.id)
                        refreshProfilesUi()
                        refreshGamesUi()
                        Toast.makeText(
                            this,
                            "已记忆：${game.appName} @ ${chosenSlot.deviceLabel} → ${chosenProfile.name}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showQuickBindProfileToGameDialog(profile: MappingProfile) {
        val gameList = repository.loadGames()
        if (gameList.isEmpty()) {
            Toast.makeText(this, "请先在「游戏库」中添加游戏后再记忆到设备", Toast.LENGTH_LONG).show()
            return
        }
        val names = gameList.map { it.appName }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("将「${profile.name}」记忆到哪个游戏？")
            .setItems(names) { _, gIdx ->
                val game = gameList[gIdx]
                val ctx = currentDeviceContext()
                val slots = DeviceContextHelper.buildDeviceSlotOptions(ctx)
                val slotLabels = slots.mapIndexed { i, opt ->
                    if (i == 0) "【当前】${opt.deviceLabel}" else opt.deviceLabel
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("选择设备环境（${game.appName}）")
                    .setItems(slotLabels) { _, sIdx ->
                        val slot = slots[sIdx]
                        repository.bindProfileToGameDevice(
                            packageName = game.packageName,
                            deviceKey = slot.deviceKey,
                            deviceLabel = slot.deviceLabel,
                            screenKey = slot.screenKey,
                            profileId = profile.id
                        )
                        repository.setActiveGamePackage(game.packageName)
                        refreshProfilesUi()
                        refreshGamesUi()
                        Toast.makeText(
                            this,
                            "已记忆：${game.appName} @ ${slot.deviceLabel} → ${profile.name}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showSwitchProfileForGameDialog(game: GameEntry) {
        val gameProfiles = repository.getProfilesForGame(game)
        if (gameProfiles.isEmpty()) {
            Toast.makeText(this, "该游戏暂无关联配置，请先新建或绑定", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = gameProfiles.map {
            val isDefault = if (game.defaultProfileId == it.id) "（默认）" else ""
            val tag = it.deviceTag?.let { t -> " [$t]" } ?: ""
            "${it.name}$isDefault$tag"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择要编辑/设为当前的配置（${game.appName}）")
            .setItems(labels) { _, which ->
                val selected = gameProfiles[which]
                repository.setActiveGamePackage(game.packageName)
                repository.setActiveProfileId(selected.id)
                refreshProfilesUi()
                refreshGamesUi()
                Toast.makeText(this, "已切换为：${selected.name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showManageBindingsDialog(game: GameEntry) {
        if (game.deviceBindings.isEmpty()) {
            Toast.makeText(this, "该游戏暂无设备记忆条目", Toast.LENGTH_SHORT).show()
            return
        }
        val allProfiles = repository.loadProfiles().associateBy { it.id }
        val labels = game.deviceBindings.map { b ->
            val pName = allProfiles[b.profileId]?.name ?: "已删除配置"
            "${b.deviceLabel} → $pName（点击删除）"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("设备记忆管理 - ${game.appName}")
            .setItems(labels) { _, which ->
                val target = game.deviceBindings[which]
                repository.removeGameDeviceBinding(game.packageName, target.deviceKey)
                refreshProfilesUi()
                refreshGamesUi()
                Toast.makeText(this, "已移除记忆：${target.deviceLabel}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showCreateProfileDialog(targetGame: GameEntry?) {
        val ctx = currentDeviceContext()
        val items = arrayOf(
            "3D 手柄动作预设",
            "3D 键鼠动作预设（WASD + 鼠标视角）",
            "复制当前选中配置"
        )
        AlertDialog.Builder(this)
            .setTitle(if (targetGame != null) "为「${targetGame.appName}」新建配置" else "选择新配置模板")
            .setItems(items) { _, which ->
                val defaultHint = if (targetGame != null) {
                    "${targetGame.appName} - ${if (which == 1) "键鼠" else ctx.inputLabel}"
                } else {
                    if (which == 0) "例如：原神（小鸡/小米手柄）" else "例如：原神（键鼠）"
                }
                val input = EditText(this).apply {
                    hint = defaultHint
                    if (targetGame != null) {
                        setText(defaultHint)
                        setSelection(text.length)
                    }
                }
                AlertDialog.Builder(this)
                    .setTitle("输入配置名称")
                    .setView(input)
                    .setPositiveButton("创建") { _, _ ->
                        val fallback = if (which == 1) "键鼠配置 ${profiles.size + 1}" else "手柄配置 ${profiles.size + 1}"
                        val name = input.text.toString().trim().ifEmpty { fallback }
                        val profile = when (which) {
                            0 -> MappingProfile.createDefault3DActionPreset(name)
                            1 -> MappingProfile.createDefaultKeyboardMousePreset(name)
                            else -> repository.getActiveProfile().deepCopy(newName = name)
                        }
                        profile.gamePackageName = targetGame?.packageName
                        profile.deviceTag = if (targetGame != null) ctx.displayLabel else null
                        repository.saveProfile(profile)
                        if (targetGame != null) {
                            repository.bindProfileToGameDevice(
                                packageName = targetGame.packageName,
                                deviceKey = ctx.deviceKey,
                                deviceLabel = ctx.displayLabel,
                                screenKey = ctx.screenKey,
                                profileId = profile.id
                            )
                            repository.setActiveGamePackage(targetGame.packageName)
                        }
                        repository.setActiveProfileId(profile.id)
                        refreshProfilesUi()
                        refreshGamesUi()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .show()
    }

    // endregion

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
                val injector = ShizukuBridge.injector
                val text = injector?.listInputDevices() ?: "未检测到外设"
                lastRawInputDevicesText = text
                val debugInfo = try { injector?.getLastInputDebugInfo().orEmpty() } catch (_: Throwable) { "" }
                binding.tvGamepadStatus.text = if (debugInfo.isNotBlank() && debugInfo != "尚未收到按键事件") {
                    "$text\n$debugInfo"
                } else {
                    text
                }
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

        val memories = repository.describeProfileMemories(active.id)
        binding.tvProfileBindingInfo.text = if (memories.isNotEmpty()) {
            "已记忆到：${memories.joinToString("；")}"
        } else {
            "通用配置（未绑定到具体游戏）"
        }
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
