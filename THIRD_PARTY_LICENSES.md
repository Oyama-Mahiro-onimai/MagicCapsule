# Third-Party Open-Source Licenses

MagicCapsule（灵动胶囊助手）仅依赖以下公开开源组件，不包含任何闭源二进制库或专有 SDK（Apache-2.0 与 GPL-3.0 完全兼容）：

| 组件 | 项目地址 / 归属 | 开源协议 |
| :--- | :--- | :--- |
| **AndroidX Core / Activity / Lifecycle** | Android Open Source Project (Google) | Apache License 2.0 |
| **Jetpack Compose (UI / Foundation / Material 3)** | Android Open Source Project (Google) | Apache License 2.0 |
| **Kotlin Standard Library & Coroutines** | JetBrains s.r.o. | Apache License 2.0 |
| **Material Symbols (Vector Icons)** | Google Fonts / Material Design | Apache License 2.0 |
| **Shizuku API & Provider (`dev.rikka.shizuku`)** | RikkaApps | Apache License 2.0 |

> 注：针对荣耀、华为、小米、vivo 等系统原生胶囊/实况窗的适配均采用运行时只读反射与标准系统 Intent/Bundle 字段交互，未打包或分发任何厂商私有 JAR / APK / SO 文件。
