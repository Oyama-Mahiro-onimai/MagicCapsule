# MagicCapsule（灵动胶囊助手）

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white" alt="Android" />
  <img src="https://img.shields.io/badge/Language-Kotlin-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin" />
</p>


一个基于 **Jetpack Compose + Material 3 Expressive** 构建的开源 Android 应用（`minSdk = 31` / `compileSdk = 35` / `targetSdk = 35`），面向多品牌国产定制 ROM 与原生 Android 16+，提供**原生灵动胶囊 / 实况窗 / Live Updates** 与**全品牌通用悬浮横幅 / 迷你胶囊 / 贴边圆点**双引擎实时同步体验，免 Root 即可覆盖通知镜像、音乐与视频双源同控、实时 LRC 歌词、多地图融合导航、本地防撤回日志与全链路手动自检。

## 核心特性（v213.0.0）

- **Material 3 Expressive 视觉焕新 & Liquid Glass 桌面图标**：
  - 全新悬浮大药丸底部导航栏（`M3ExpressiveFloatingNavBar`）、Emphasized 强调体字阶、物理弹簧动效 Token 与 Material Symbols Rounded 矢量图标，搭配全密度自适应液态玻璃（Liquid Glass）新桌面图标。
- **多品牌独立分包胶囊引擎（自动路由 + 无缝兜底）**：
  - **荣耀 MagicOS 8 / 9 / 10**（`capsule/honor/MagicCapsuleBridge.kt`、`HonorFrameworkExBridge.kt`）：纯反射接入 `CapsuleData` / `StatusBarData` / `AodData` 完整协议，全面补齐 MagicOS 10.0（API 36）新增字段（`setMainText`、`setSubText`、`setCustomBrandColor`、`setCapsuleType`、`setDynamicCardShowFlag`、`setTextChangeNeedAnim`、`setCardCustomColors`、`setDisplayDuration`），并在 MagicOS 10+ 遇白名单限制时自动启用通用悬浮胶囊无缝兜底；同时接入 `AudioManagerEx.getAudioFocusInfoEx()` 与 `AudioPlaybackConfigurationEx.isActive()` 增强音频焦点与活跃流判定。
  - **华为 HarmonyOS / EMUI**（`capsule/huawei/HuaweiLiveCapsuleBridge.kt`）：接入 `notification.live.*` 实况窗协议，实况窗开关关闭时自动无缝回退通用悬浮胶囊。
  - **Android 16+ 原生 Live Updates / 小米 HyperOS / vivo OriginOS**：分包适配 `POST_PROMOTED_NOTIFICATIONS`、小米焦点通知与 vivo SuperX 协议，非白名单场景自动回退通用悬浮层。
- **120Hz 超级丝滑通用悬浮胶囊（三态交互 + 双重防误触锁）**：
  - 支持**展开卡片 ↔ 迷你胶囊 ↔ 顶部/贴边小圆点**三态自由切换与 3 套可选动画曲线（非线性弹簧 / 平滑 / 线性）。
  - 支持 `VelocityTracker` + 120Hz `Choreographer` 指数阻尼惯性拖拽滑行与拖拽中实时刷新歌词零卡顿；静止态 `preferredRefreshRate = 0f` 交还系统 LTPO 自由降频省电。
  - 支持**双击唤出跟随式快捷菜单**、**长按 0.55s 原地防误触锁 / 解锁**以及**触摸透传锁（通知栏一键解锁）**，游戏防误触无压力。
  - **重要横幅防错过**：停留时长支持 `2–30 秒`，白名单应用、聊天消息、验证码、低电量等重要横幅超时自动收起为顶部提醒胶囊待查。
- **音乐 + 视频双源独立同控 & 前台应用自动切换**：
  - 展开卡片与迷你胶囊快捷菜单支持**同时独立控制音乐与视频两个媒体源**（按包名定向派发播控指令，支持视频 `rewind/forward` 通知动作兜底）。
  - 新增 `ForegroundAppDetector`（基于标准 `UsageStatsManager`），双源共存时**前台切视频自动切视频、切音乐或非视频应用自动切回音乐**；内置 300ms 跨源仲裁防抖、同曲 `duration <= 0` 防归零兜底，以及平台静默撤销通知时的暂停态媒体保活。
- **双独立联网 LRC 歌词引擎 & 自定义词库选择**：
  - 胶囊专用 `LrcCapsuleLyricEngine` 与横幅专用 `BannerLrcLyricEngine` 物理隔离，搭配独立 4 线程 `lrcNetworkExecutor` 与 TCP-443 实时延迟动态路由（`LrcNetworkRouteManager`），并支持过滤单行占位词防缓存污染。
  - 支持在设置中开启**「自定义 LRC 歌词词库」**，自由勾选酷狗 / 网易云 / QQ音乐 / LrcApi / LRCLIB。
- **多地图 Web API 胶囊导航（GNSS + IMU 融合）& TTS 音频焦点治理**：
  - 支持高德、腾讯、百度与免 Key OSRM 四大地图源，支持 GNSS 信噪比自降级 3 轴线性加速度 ENU 速度融合，支持导航语音 `duck / pause / mix` 音频焦点模式与 12 秒超时自动释放。
- **18 项全链路手动自检中心 & 本地防撤回日志系统**：
  - 内置 **18 项自检（`SelfCheckEngine`）**：覆盖权限绑定、无 Shizuku 悬浮窗 `1×1` 真实挂载探针、荣耀 Framework Ex 原生扩展实测、传入解析与传出协议校验、实机横幅与胶囊轮换测试。
  - `AppLogger` 支持 1500 行内存环 + 256KB 落盘与 `LazyColumn` 虚拟化日志页，新增**本地防撤回通知消息记录**（`[I/NotifMsg]` 独立筛选芯片）。
- **严格隐私边界**：
  - 无障碍服务严格保持 `android:canRetrieveWindowContent="false"` 且不监听任何无障碍事件，前台应用检测仅使用系统标准 `PACKAGE_USAGE_STATS` 包名查询，绝不读取屏幕内容。

## 目录结构

```text
app/src/main/
├── res/
│   ├── drawable/                # Material Symbols Rounded 矢量图标与背景资源
│   ├── layout/                  # 紧凑通知布局、胶囊小字号视图与展开卡片布局
│   └── mipmap-*/                # 全密度自适应 Liquid Glass 桌面图标
└── java/com/app/magiccapsule/
    ├── MagicCapsuleApp.kt       # Application 初始化与全局崩溃/日志挂载
    ├── capsule/                 # 跨品牌路由与发布核心
    │   ├── DeviceBrandRouter.kt
    │   ├── CapsulePublisher.kt
    │   ├── CapsuleNotificationFactory.kt
    │   ├── honor/               # MagicCapsuleBridge, HonorFrameworkExBridge
    │   ├── huawei/              # HuaweiLiveCapsuleBridge
    │   ├── xiaomi/              # XiaomiFocusBridge
    │   ├── vivo/                # VivoSuperXBridge
    │   └── android16/           # AndroidLiveUpdateBridge
    ├── crash/                   # AppLogger 精细日志与 GlobalCrashHandler 崩溃捕手
    ├── data/                    # CapsulePrefs 持久化存储
    ├── model/                   # CapsuleConfig, CapturedNotification, InstalledApp, SystemStatusSnapshot
    ├── service/                 # 通知监听、双 LRC 引擎、路由测速、前台检测、导航引擎、通用悬浮宿主、自检引擎、LTPO 调度
    └── ui/                      # M3ExpressiveDesignSystem, MainActivity, SelfCheckPage, SystemMonitorPage, SubPages 等
```

## 构建指南

### 方式一：Android Studio
1. 克隆仓库并用 Android Studio 打开根目录。
2. 连接 Android 12+（API 31+）真机，选择 `release` 或 `debug` 变体直接构建安装。

### 方式二：手机 Termux（ARM64 本地 Release R8 编译）
项目已内置阿里云 Maven 镜像、R8 压缩与资源裁剪配置，可在配置好 Android SDK 与 ARM64 `aapt2` 的 Termux 环境中直接本地出包：

```bash
rm -rf ~/MagicCapsule_v213 && mkdir -p ~/MagicCapsule_v213 && \
unzip -oq ~/storage/downloads/MagicCapsuleApp_v213.zip -d ~/MagicCapsule_v213 && \
cd ~/MagicCapsule_v213 && \
gradle :app:assembleRelease --no-daemon && \
cp app/build/outputs/apk/release/app-release.apk ~/storage/downloads/MagicCapsuleApp_v213_release.apk
```

## 权限与使用说明

- **必需权限**：通知发送权限（`POST_NOTIFICATIONS`）与系统**通知使用权**（用于捕获通知与媒体会话）。
- **悬浮窗权限（无需 Shizuku）**：通用悬浮横幅与迷你胶囊仅需系统「显示在其他应用上层（`SYSTEM_ALERT_WINDOW`）」；小米/vivo 等机型建议同时开启「后台弹出界面」并允许自启动。可在应用内「手动系统自检」运行**悬浮窗深度探针**实测是否被系统拦截。
- **可选权限**：使用情况访问权限（`PACKAGE_USAGE_STATS`，用于双源共存时精准按前台应用自动切换音乐/视频源）、定位权限（仅开启胶囊导航时使用）、无障碍服务（可选兜底通道）、Shizuku（可选用于自动授予 `WRITE_SECURE_SETTINGS` 屏蔽重复系统横幅与读取 CPU 温区/Doze 状态）。

## 制作人与致谢

- **制作人**：Oyama Mahiro、北辞☪꯭᭄ꦿ
- **特别致谢**：Chan（Pro 订阅支持与宝贵反馈）、Frazil 🧊（首批实机测试反馈）、白川（MagicOS 10.0 实机测试、框架分析样本与项目暖心赞助 ❤️）、Pro 订阅下的一只哈基米 (gemini 4 neon)（全程架构设计与多 ROM 迭代协作）

## License

Copyright © 2026 [Oyama Mahiro](https://github.com/Oyama-Mahiro-onimai), 北辞☪꯭᭄ꦿ & MagicCapsule Contributors. Original source code in this repository is licensed under the **[GNU General Public License v3.0](LICENSE)**. Any fork, redistribution, or derivative work must preserve original author attribution and release its full corresponding source code under GPL-3.0. Third-party open-source dependencies (including AndroidX, Jetpack Compose, Kotlin, Material Symbols, and Shizuku API under Apache-2.0) remain governed by their respective licenses — see [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md), [NOTICE](NOTICE), and [SECURITY.md](SECURITY.md).
