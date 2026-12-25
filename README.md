# TouchPadMapper（手柄触控映射）

基于 **Shizuku + evdev + 多点触控注入** 的免 Root 安卓手柄映射工具，专为只支持触屏操作的 3D 动作 / ARPG 手游设计。

## 核心特性

- **免 Root 原生多点触控**：通过 Shizuku `UserService` 调用 `InputManagerGlobal.injectInputEvent`（兼容 Android 8–16），支持最多 10 指并发。
- **后台稳定读取手柄**：在 Shizuku 进程内直接读取 `/dev/input/event*` 原始事件，前台全屏运行游戏时不会被抢占焦点，并自动通过 `getevent -p` 校准摇杆轴范围。
- **完整 3D 动作映射**：
  - 按键点击 / 长按（支持 A/B/X/Y、LB/RB、LT/RT、L3/R3、方向键）
  - 左摇杆虚拟轮盘（先中心落点再拖拽，适配浮动摇杆，支持死区与半径调节）
  - 右摇杆 3D 视角平滑滑动（60Hz 相对位移 + 到达边界自动无缝重置，支持无限 360° 转向与灵敏度调节）
- **悬浮窗可视化编辑**：进入游戏后点击悬浮球 `🎮` 切换编辑模式，直接拖拽摆放键位，点按节点可改键或调灵敏度。

## GitHub Actions 自动打包 APK

1. 在 GitHub 创建一个新仓库，将本工程根目录推送上去：
   ```bash
   git init
   git add .
   git commit -m "Initial commit: TouchPadMapper"
   git branch -M main
   git remote add origin https://github.com/<你的用户名>/<仓库名>.git
   git push -u origin main
   ```
2. 打开仓库的 **Actions** 页面，等待 `Build Android APK` 工作流跑完（约 1–2 分钟）。
3. 在工作流底部的 **Artifacts** 中下载 `TouchPadMapper-debug-apk` 解压即可安装。

## 手机端使用步骤

1. 启动 **Shizuku**（无线调试激活）。
2. 连接蓝牙或有线手柄（Xbox / Switch Pro / DualSense / 飞智 / 盖世小鸡等标准 HID 手柄）。
3. 打开 **手柄触控映射**，依次点击 **授权 Shizuku** 和 **悬浮窗权限**。
4. 点击 **刷新手柄列表** 确认已识别到 `/dev/input/eventX` 手柄设备。
5. 点击 **启动映射悬浮窗**，切入游戏后点击屏幕左侧 `🎮` 悬浮球进入编辑模式，把键位拖到对应按钮上再点 **完成** 即可开玩。

> **ColorOS / 氧OS / MIUI 提示**：建议将本应用加入后台电池优化白名单并锁定后台；如遇到系统拦截模拟触控，请在开发者选项中开启「禁用权限监控」或「允许模拟点击」。
