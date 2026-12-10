package com.app.magiccapsule.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.app.magiccapsule.R
import com.app.magiccapsule.model.CapsuleConfig
import com.app.magiccapsule.model.SystemStatusSnapshot
import com.app.magiccapsule.service.SystemPropertyProfile
import com.app.magiccapsule.service.SystemStatusMonitor
import kotlin.math.roundToInt
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation

@Composable
fun SystemMonitorPage(
    config: CapsuleConfig,
    snapshot: SystemStatusSnapshot,
    onUpdateMonitorConfig: ((CapsuleConfig) -> CapsuleConfig) -> Unit,
    onRefreshNow: () -> Unit,
    onPushToCapsule: () -> Unit,
    onRequestShizuku: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(max = 600.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. 空闲常驻天气胶囊（低功耗自动经纬度定位 + 分钟级降水）
        IdleWeatherCapsuleSection(
            config = config,
            onUpdateMonitorConfig = onUpdateMonitorConfig
        )

        // 1. 实时状态与胶囊预览
        ThemedSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StatusIconRow(
                        iconRes = R.drawable.ic_px_battery,
                        text = if (snapshot.shizukuEnhanced) "实时状态（Shizuku 增强已就绪）" else "实时状态（基础内核直读）",
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(snapshot.updatedAt, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    text = "胶囊预览：${config.sysCapsuleTitlePrefix.ifBlank { "设备监控" }} · ${SystemStatusMonitor.buildCustomTitle(snapshot, config)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = SystemStatusMonitor.buildCustomSummaryLine(snapshot, config),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!snapshot.shizukuEnhanced) {
                    OutlinedButton(onClick = onRequestShizuku, modifier = Modifier.fillMaxWidth()) {
                        Text("授权 Shizuku 以解锁 CPU 温区与 Doze 状态")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onRefreshNow, modifier = Modifier.weight(1f)) {
                        Text("立即刷新")
                    }
                    Button(onClick = onPushToCapsule, modifier = Modifier.weight(1f)) {
                        Text("推送到胶囊")
                    }
                }
            }
        }

        // 1.5 系统属性表与硬件自适应摘要（SystemProperties + Settings）
        val sysPropCtx = LocalContext.current
        val sysPropEntries = remember(snapshot.updatedAt) {
            SystemPropertyProfile.collectDiagnosticEntries(sysPropCtx)
        }
        ThemedSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusIconRow(
                    iconRes = R.drawable.ic_px_info,
                    text = "系统属性自适应（SystemProperties）",
                    tint = MaterialTheme.colorScheme.secondary
                )
                sysPropEntries.forEach { (k, v) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(k, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(v, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // 2. 常时监控与自定义指标
        ThemedSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatusIconRow(
                    iconRes = R.drawable.ic_px_tune,
                    text = "常时监控与胶囊展示字段自定义",
                    tint = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("开启常时监控（常驻胶囊实时刷新）", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "仅亮屏时按间隔刷新，息屏自动休眠；若已手动锁定音乐等通知则不会覆盖",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.sysContinuousMonitor,
                        onCheckedChange = { c -> onUpdateMonitorConfig { it.copy(sysContinuousMonitor = c) } }
                    )
                }
                if (config.sysContinuousMonitor) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "常时监控采样间隔：${config.sysMonitorIntervalSec} 秒",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = config.sysMonitorIntervalSec.toFloat(),
                            onValueChange = { v ->
                                onUpdateMonitorConfig { it.copy(sysMonitorIntervalSec = v.roundToInt().coerceIn(3, 60)) }
                            },
                            valueRange = 3f..60f
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("监控数据自动走双文案轮播（image_text_text）", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "自动拆分为主文案（如 23% -837mA）与副文案（如 32.1°C 120Hz）在胶囊中交替轮播",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.sysMonitorDualTextCarousel,
                        onCheckedChange = { c -> onUpdateMonitorConfig { it.copy(sysMonitorDualTextCarousel = c) } }
                    )
                }

                OutlinedTextField(
                    value = config.sysCapsuleTitlePrefix,
                    onValueChange = { v -> onUpdateMonitorConfig { it.copy(sysCapsuleTitlePrefix = v) } },
                    label = { Text("监控胶囊业务名称前缀") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("选择在胶囊中展示的指标字段：", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = config.sysShowBatteryCurrent,
                        onClick = { onUpdateMonitorConfig { it.copy(sysShowBatteryCurrent = !it.sysShowBatteryCurrent) } },
                        label = { Text("电量/电流") }
                    )
                    FilterChip(
                        selected = config.sysShowTempThermal,
                        onClick = { onUpdateMonitorConfig { it.copy(sysShowTempThermal = !it.sysShowTempThermal) } },
                        label = { Text("温度/温控") }
                    )
                    FilterChip(
                        selected = config.sysShowRam,
                        onClick = { onUpdateMonitorConfig { it.copy(sysShowRam = !it.sysShowRam) } },
                        label = { Text("内存 RAM") }
                    )
                    FilterChip(
                        selected = config.sysShowRefreshRate,
                        onClick = { onUpdateMonitorConfig { it.copy(sysShowRefreshRate = !it.sysShowRefreshRate) } },
                        label = { Text("刷新率 Hz") }
                    )
                    FilterChip(
                        selected = config.sysShowNetwork,
                        onClick = { onUpdateMonitorConfig { it.copy(sysShowNetwork = !it.sysShowNetwork) } },
                        label = { Text("网络带宽") }
                    )
                    FilterChip(
                        selected = config.sysShowDoze,
                        onClick = { onUpdateMonitorConfig { it.copy(sysShowDoze = !it.sysShowDoze) } },
                        label = { Text("Doze 状态") }
                    )
                }
            }
        }

        // 3. 自定义状态变化事件触发胶囊弹出
        ThemedSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("状态变化自动弹胶囊总开关", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "按下方勾选的条件在设备状态变化时自动弹出灵动胶囊",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = config.enableSystemStatusMonitor,
                        onCheckedChange = { c -> onUpdateMonitorConfig { it.copy(enableSystemStatusMonitor = c) } }
                    )
                }

                TriggerToggleRow(
                    "监听全量系统状态广播（总开关）",
                    "开启后按下方勾选的细分广播分类实时弹出胶囊（媒体播放中短时插播并自动恢复）",
                    config.sysTriggerAllBroadcasts
                ) { c ->
                    onUpdateMonitorConfig { it.copy(sysTriggerAllBroadcasts = c) }
                }
                if (config.sysTriggerAllBroadcasts) {
                    TriggerToggleRow("蓝牙开关与设备连接/断开", "蓝牙启停及蓝牙耳机/外设连接或断开时弹出", config.sysTriggerBluetooth) { c ->
                        onUpdateMonitorConfig { it.copy(sysTriggerBluetooth = c) }
                    }
                    TriggerToggleRow("Wi-Fi 与飞行模式切换", "Wi-Fi 启停或飞行模式切换时弹出", config.sysTriggerWifiAirplane) { c ->
                        onUpdateMonitorConfig { it.copy(sysTriggerWifiAirplane = c) }
                    }
                    TriggerToggleRow("个人热点开关切换", "开启或关闭个人热点（Wi-Fi 热点）时弹出胶囊提示", config.sysTriggerHotspot) { c ->
                        onUpdateMonitorConfig { it.copy(sysTriggerHotspot = c) }
                    }
                    TriggerToggleRow("省电模式与系统低电量警告", "系统省电模式开关、低电量警告及电量恢复时弹出", config.sysTriggerPowerSave) { c ->
                        onUpdateMonitorConfig { it.copy(sysTriggerPowerSave = c) }
                    }
                    TriggerToggleRow("勿扰模式状态变更", "开启优先/闹钟/完全静音或关闭勿扰时弹出", config.sysTriggerDnd) { c ->
                        onUpdateMonitorConfig { it.copy(sysTriggerDnd = c) }
                    }
                    TriggerToggleRow("有线耳机插拔与音频切回扬声器", "耳机插拔或音频输出切换至扬声器时弹出", config.sysTriggerHeadsetAudio) { c ->
                        onUpdateMonitorConfig { it.copy(sysTriggerHeadsetAudio = c) }
                    }
                    TriggerToggleRow("手电 / 流量 / 旋转 / 护眼 / NFC / 深色模式", "手电筒、移动数据、自动旋转、护眼、NFC、定位、深浅色或时区变更时弹出", config.sysTriggerSystemToggles) { c ->
                        onUpdateMonitorConfig { it.copy(sysTriggerSystemToggles = c) }
                    }
                    TriggerToggleRow("应用安装卸载 / 底座 / 存储空间预警", "安装/更新/卸载应用、连接底座或存储空间不足时弹出", config.sysTriggerAppStorage) { c ->
                        onUpdateMonitorConfig { it.copy(sysTriggerAppStorage = c) }
                    }
                }
                RecentSystemBroadcastEventsSection()
                TriggerToggleRow("进度通知智能标题前缀", "开启：按场景自动加「下载中 / 上传中 / 安装中 / 进度」前缀；关闭：仅显示百分比圆环并保留原标题", config.downloadProgressTitlePrefix) { c ->
                    onUpdateMonitorConfig { it.copy(downloadProgressTitlePrefix = c) }
                }
                TriggerToggleRow("充放电接入 / 断开", "接入快充、USB/无线充或拔出电源时弹出", config.sysTriggerPowerChange) { c ->
                    onUpdateMonitorConfig { it.copy(sysTriggerPowerChange = c) }
                }
                TriggerToggleRow("低电量自定义预警", "未充电且电量低于阈值时弹出提醒", config.sysTriggerLowBattery) { c ->
                    onUpdateMonitorConfig { it.copy(sysTriggerLowBattery = c) }
                }
                if (config.sysTriggerLowBattery) {
                    Text(
                        text = "低电量触发阈值：${config.sysLowBatteryThreshold}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = config.sysLowBatteryThreshold.toFloat(),
                        onValueChange = { v ->
                            onUpdateMonitorConfig { it.copy(sysLowBatteryThreshold = v.roundToInt().coerceIn(5, 50)) }
                        },
                        valueRange = 5f..50f
                    )
                }

                TriggerToggleRow("高温 / 系统温控预警", "系统温控达偏热以上或电池温度超阈值时弹出", config.sysTriggerThermalAlert) { c ->
                    onUpdateMonitorConfig { it.copy(sysTriggerThermalAlert = c) }
                }
                if (config.sysTriggerThermalAlert) {
                    Text(
                        text = "温度触发阈值：${config.sysThermalTempThresholdC}°C",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = config.sysThermalTempThresholdC.toFloat(),
                        onValueChange = { v ->
                            onUpdateMonitorConfig { it.copy(sysThermalTempThresholdC = v.roundToInt().coerceIn(36, 52)) }
                        },
                        valueRange = 36f..52f
                    )
                }

                TriggerToggleRow("响铃 / 震动 / 静音切换", "切换系统情景模式时弹出确认", config.sysTriggerRingerChange) { c ->
                    onUpdateMonitorConfig { it.copy(sysTriggerRingerChange = c) }
                }
                TriggerToggleRow("网络切换（Wi-Fi / 移动数据 / 离线）", "网络类型变更时弹出提示", config.sysTriggerNetworkChange) { c ->
                    onUpdateMonitorConfig { it.copy(sysTriggerNetworkChange = c) }
                }
                TriggerToggleRow("屏幕刷新率切换（Hz）", "LTPO 刷新率档位变化时弹出提示", config.sysTriggerRefreshRateChange) { c ->
                    onUpdateMonitorConfig { it.copy(sysTriggerRefreshRateChange = c) }
                }
                TriggerToggleRow("高内存占用预警（RAM）", "系统内存占用超过阈值时弹出提醒", config.sysTriggerHighRam) { c ->
                    onUpdateMonitorConfig { it.copy(sysTriggerHighRam = c) }
                }
                if (config.sysTriggerHighRam) {
                    Text(
                        text = "内存占用触发阈值：${config.sysHighRamThresholdPercent}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = config.sysHighRamThresholdPercent.toFloat(),
                        onValueChange = { v ->
                            onUpdateMonitorConfig { it.copy(sysHighRamThresholdPercent = v.roundToInt().coerceIn(60, 95)) }
                        },
                        valueRange = 60f..95f
                    )
                }
                TriggerToggleRow("Shizuku Doze 状态变更", "需已授权 Shizuku，检测到深睡状态变化时弹出", config.sysTriggerDozeChange) { c ->
                    onUpdateMonitorConfig { it.copy(sysTriggerDozeChange = c) }
                }
            }
        }
    }
}

@Composable
private fun TriggerToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}


@Composable
private fun RecentSystemBroadcastEventsSection() {
    val events by SystemStatusMonitor.recentBroadcastEvents.collectAsState()
    ThemedSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "最近捕获的系统广播记录（实时更新）",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            if (events.isEmpty()) {
                Text(
                    text = "暂无新广播事件，切换蓝牙/Wi-Fi/勿扰/深色模式或插拔电源后将在此实时记录并弹胶囊。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                events.forEach { line ->
                    Text(
                        text = "• $line",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}


@Composable
private fun IdleWeatherCapsuleSection(
    config: CapsuleConfig,
    onUpdateMonitorConfig: ((CapsuleConfig) -> CapsuleConfig) -> Unit
) {
    val ctx = LocalContext.current
    val weather by com.app.magiccapsule.service.WeatherCapsuleEngine.snapshot.collectAsState()
    val alertHistory by com.app.magiccapsule.service.WeatherCapsuleEngine.alertHistory.collectAsState()
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.app.magiccapsule.service.WeatherCapsuleEngine.ensureHistoryLoaded(ctx)
    }
    ThemedSettingsCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "空闲常驻天气胶囊（分钟级降水）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "默认关闭；仅在无音乐/导航/消息时轻显天气，有事件立即让位，零硬编码 Key",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = config.enableIdleWeatherCapsule,
                    onCheckedChange = { enabled ->
                        onUpdateMonitorConfig { it.copy(enableIdleWeatherCapsule = enabled) }
                    }
                )
            }
            if (config.enableIdleWeatherCapsule) {
                val statusLine = when {
                    weather.valid -> "${weather.conditionLabel} ${weather.tempC}°C" +
                        (if (weather.rainForecast.isNotBlank()) " ◈ ${weather.rainForecast}" else " ◈ 近期无明显降水") +
                        "（${weather.sourceLabel} ${weather.updatedAt}）"
                    weather.errorMsg.isNotBlank() -> weather.errorMsg
                    else -> "等待首次拉取天气数据..."
                }
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (weather.latLonLabel.isNotBlank()) {
                    Text(
                        text = "当前解析坐标：${weather.latLonLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (weather.alerts.isNotEmpty()) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "当前生效预警（共 ${weather.alerts.size} 条）",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            )
                            weather.alerts.forEachIndexed { idx, alert ->
                                val badge = when (alert.severity) {
                                    4 -> "[红警]"
                                    3 -> "[橙警]"
                                    2 -> "[黄警]"
                                    else -> "[蓝警]"
                                }
                                Text(
                                    text = "${idx + 1}. $badge ${alert.title}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
                if (weather.valid) {
                    Text(
                        text = "细化实况：体感 ${weather.apparentTempC}°C · 湿度 ${weather.humidityPct}% · 风速 ${weather.windKmh} km/h · 更新 ${weather.updatedAt}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (weather.dailyTimeline.isNotEmpty()) {
                    var showPast7Days by remember { mutableStateOf(false) }
                    val pastDays = weather.dailyTimeline.filter { it.dayOffset < 0 }.sortedByDescending { it.dayOffset }
                    val futureDays = weather.dailyTimeline.filter { it.dayOffset >= 0 }.sortedBy { it.dayOffset }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilterChip(
                                    selected = !showPast7Days,
                                    onClick = { showPast7Days = false },
                                    label = { Text("今日 + 后7天 (${futureDays.size}天)") }
                                )
                                FilterChip(
                                    selected = showPast7Days,
                                    onClick = { showPast7Days = true },
                                    label = { Text("前7天历史 (${pastDays.size}天)") }
                                )
                            }
                            val displayList = if (showPast7Days) pastDays else futureDays
                            displayList.forEach { day ->
                                val precipText = when {
                                    day.precipMm >= 0.1 -> String.format(java.util.Locale.US, "%.1fmm", day.precipMm)
                                    day.precipProbPct >= 20 -> "降水${day.precipProbPct}%"
                                    else -> "无明显降水"
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${day.shortDateLabel} · ${day.conditionLabel}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (day.dayOffset == 0) FontWeight.Bold else FontWeight.Normal,
                                        color = if (day.dayOffset == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${day.tempMinC}°~${day.tempMaxC}°C · $precipText · 风${day.windMaxKmh}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { com.app.magiccapsule.service.WeatherCapsuleEngine.refreshNow(ctx, force = true) },
                        modifier = Modifier.weight(1f)
                    ) { Text("立即刷新天气") }
                    OutlinedButton(
                        onClick = {
                            if (weather.alerts.isNotEmpty()) {
                                com.app.magiccapsule.service.WeatherCapsuleEngine.playActiveAlertsCarouselNow(ctx, config)
                            } else {
                                com.app.magiccapsule.service.WeatherCapsuleEngine.previewDemoMultiAlertCarousel(ctx, config)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (weather.alerts.isNotEmpty()) "胶囊轮播预警" else "测试预警轮播") }
                }
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "气象预警历史记录（最近 ${alertHistory.size} 条）",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (alertHistory.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { com.app.magiccapsule.service.WeatherCapsuleEngine.clearAlertHistory(ctx) }
                                ) { Text("清空") }
                            }
                        }
                        if (alertHistory.isEmpty()) {
                            Text(
                                text = "暂无历史预警记录。触发台风/冰雹/寒潮/大风/短临降雨提醒后将自动持久化记录在此。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            alertHistory.take(12).forEach { line ->
                                Text(
                                    text = "• $line",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                TriggerToggleRow(
                    "低功耗自动定位经纬度",
                    "仅用系统网络/融合定位缓存，不开高耗电 GPS，精准获取街道级降水预报",
                    config.weatherAutoLocation
                ) { c -> onUpdateMonitorConfig { it.copy(weatherAutoLocation = c) } }
                TriggerToggleRow(
                    "重要气象预警 / 突发降雨定时中断插播",
                    "台风、冰雹、寒潮、大风等持续预警按下方周期定时轮播提醒，新预警或升级立即插播，结束后自动恢复媒体",
                    config.weatherRainInterruptAlert
                ) { c -> onUpdateMonitorConfig { it.copy(weatherRainInterruptAlert = c) } }
                if (config.weatherRainInterruptAlert) {
                    Column {
                        Text(
                            text = "持续预警定时中断提醒间隔：每 ${config.weatherAlertRepeatIntervalMin} 分钟",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = config.weatherAlertRepeatIntervalMin.toFloat(),
                            onValueChange = { v ->
                                onUpdateMonitorConfig { it.copy(weatherAlertRepeatIntervalMin = v.roundToInt().coerceIn(15, 360)) }
                            },
                            valueRange = 15f..360f
                        )
                    }
                    Column {
                        Text(
                            text = "单条预警胶囊显示时长：${config.weatherAlertSingleDurationSec} 秒",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = config.weatherAlertSingleDurationSec.toFloat(),
                            onValueChange = { v ->
                                onUpdateMonitorConfig { it.copy(weatherAlertSingleDurationSec = v.roundToInt().coerceIn(3, 12)) }
                            },
                            valueRange = 3f..12f
                        )
                    }
                    Column {
                        Text(
                            text = "多条预警轮播切换间隔：${config.weatherAlertMultiGapSec} 秒（0 秒为无缝连播）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Slider(
                            value = config.weatherAlertMultiGapSec.toFloat(),
                            onValueChange = { v ->
                                onUpdateMonitorConfig { it.copy(weatherAlertMultiGapSec = v.roundToInt().coerceIn(0, 10)) }
                            },
                            valueRange = 0f..10f
                        )
                    }
                }
                TriggerToggleRow(
                    "横屏游戏 / 全屏自动隐身避让",
                    "横屏时自动隐藏空闲天气胶囊，绝不遮挡视野",
                    config.weatherHideInLandscape
                ) { c -> onUpdateMonitorConfig { it.copy(weatherHideInLandscape = c) } }
                Column {
                    Text(
                        text = "细化天气自动刷新间隔：每 ${config.weatherRefreshIntervalMin} 分钟（默认 15 分钟 · 息屏休眠）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = config.weatherRefreshIntervalMin.toFloat(),
                        onValueChange = { v ->
                            onUpdateMonitorConfig { it.copy(weatherRefreshIntervalMin = v.roundToInt().coerceIn(15, 120)) }
                        },
                        valueRange = 15f..120f
                    )
                }
                OutlinedTextField(
                    value = config.weatherManualLatLon,
                    onValueChange = { v -> onUpdateMonitorConfig { it.copy(weatherManualLatLon = v.trim()) } },
                    label = { Text("手动经纬度兜底（可选，如 30.2741,120.1551）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                var showCaiyunToken by remember { mutableStateOf(false) }
                OutlinedTextField(
                    value = config.weatherCaiyunToken,
                    onValueChange = { v -> onUpdateMonitorConfig { it.copy(weatherCaiyunToken = v.trim()) } },
                    label = { Text("彩云天气 Token（可选，填个人免费 Token 解锁国内 1 分钟级雷达）") },
                    singleLine = true,
                    visualTransformation = if (showCaiyunToken) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false
                    ),
                    trailingIcon = {
                        IconButton(onClick = { showCaiyunToken = !showCaiyunToken }) {
                            Icon(
                                painter = painterResource(
                                    if (showCaiyunToken) R.drawable.ic_md_visibility_off else R.drawable.ic_md_visibility
                                ),
                                contentDescription = if (showCaiyunToken) "隐藏 Token" else "显示 Token"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
