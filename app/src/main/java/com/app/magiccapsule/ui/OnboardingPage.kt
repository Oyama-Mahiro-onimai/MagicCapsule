package com.app.magiccapsule.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.app.magiccapsule.R
import com.app.magiccapsule.model.CapsuleConfig
import kotlinx.coroutines.delay

/**
 * 方案 A：冷启动品牌开屏页（平滑淡入缩放，约 800ms 后自动过渡进入引导页或主页）
 */
@Composable
fun LaunchSplashOverlay(
    isFrameworkSupported: Boolean,
    onFinished: () -> Unit
) {
    val alphaAnim = remember { Animatable(0f) }
    val scaleAnim = remember { Animatable(0.92f) }

    LaunchedEffect(Unit) {
        alphaAnim.animateTo(1f, animationSpec = tween(280, easing = FastOutSlowInEasing))
        scaleAnim.animateTo(1f, animationSpec = tween(220, easing = FastOutSlowInEasing))
        delay(550L)
        alphaAnim.animateTo(0f, animationSpec = tween(220, easing = FastOutSlowInEasing))
        onFinished()
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = alphaAnim.value
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                },
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 32.dp)
            ) {
                PixelIconBadge(
                    iconRes = R.drawable.ic_px_home_filled,
                    badgeSizeDp = 76,
                    iconSizeDp = 40,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = "灵动胶囊助手",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isFrameworkSupported) {
                        "荣耀原生灵动胶囊 · 多协议开源工具"
                    } else {
                        "多品牌灵动胶囊与顶层横幅 · 本地优先"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = "官方仓库 · Oyama-Mahiro-onimai/MagicCapsule",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                Text(
                    text = "完全免费 · 严禁商用与倒卖 · 付费购买请立即退款",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

/**
 * Android Auto 风格全屏阅读页：《数据声明》《安全信息》《用户协议》（开屏页与设置页共用）
 * tab: 0=用户协议, 1=数据声明, 2=安全信息
 */
@Composable
fun LegalPolicyDialog(
    initialTab: Int = 1,
    onOpenGithub: () -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    val scrollState = rememberScrollState()

    LaunchedEffect(activeTab) {
        scrollState.scrollTo(0)
    }

    val pageTitle = when (activeTab) {
        1 -> "数据声明"
        2 -> "安全信息"
        else -> "用户协议"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // 极简顶部返回栏（参考 Android Auto）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_px_arrow_back),
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 24.dp)
                        .padding(top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    // 大标题（参考 Android Auto headlineLarge）
                    Text(
                        text = pageTitle,
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )

                    // 轻量三页切换胶囊
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = activeTab == 1,
                            onClick = { activeTab = 1 },
                            label = { Text("数据声明") }
                        )
                        FilterChip(
                            selected = activeTab == 2,
                            onClick = { activeTab = 2 },
                            label = { Text("安全信息") }
                        )
                        FilterChip(
                            selected = activeTab == 0,
                            onClick = { activeTab = 0 },
                            label = { Text("用户协议") }
                        )
                    }

                    // 正文小节标题
                    Text(
                        text = pageTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )

                    val bodyStyle = MaterialTheme.typography.bodyMedium.copy(lineHeight = 23.sp)
                    val bodyColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.88f)

                    when (activeTab) {
                        1 -> {
                            Text(
                                text = "灵动胶囊助手的核心功能（通知镜像、媒体控制、智能提码与悬浮胶囊）均在设备本地离线运行。仅当您主动启用「LRC 实时歌词」或「胶囊导航」时，部分功能需要使用无线数据连接，您必须承担相应的数据流量费。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "授予通知使用权后，灵动胶囊助手会在设备本地内存中读取其他应用的通知标题、正文、图标、专辑封面、播放进度与操作按钮，以便将其呈现在状态栏胶囊或悬浮横幅中，并在本地提取验证码、取件码与取餐码。此类数据绝不持久化上传，也不会向任何第三方共享。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "仅当您主动启用「胶囊导航」时，应用会访问设备的 GPS 位置数据与旋转矢量/地磁传感器，用于规划路线、计算 360° 实时朝向与播报剩余距离。路线结果仅暂存于本机缓存目录以支持弱网使用，到达终点或结束导航时自动清除；息屏瞬间将自动注销定位与传感器监听。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "启用「胶囊导航」时，应用仅向您选定的第三方地图服务商（高德、腾讯、百度或 OSRM）发送起终点坐标；启用「LRC 实时歌词」时，仅向公开词库发送歌曲名、歌手与时长。要详细了解这些服务商如何处理收到的信息，请参阅其各自的相关文档与隐私政策。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "本应用无自建服务器、无账号体系、无广告或统计 SDK，也不收集 IMEI、OAID、手机号或通讯录。无障碍服务已在系统配置中显式声明 canRetrieveWindowContent=\"false\"，从系统层面禁止读取屏幕文字、输入框内容或密码；完整源码公开于 GitHub，供您随时查阅与审计。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                        }
                        2 -> {
                            Text(
                                text = "务必安全驾驶与出行。遵守所有法律，时刻注意路况。",
                                style = bodyStyle,
                                fontWeight = FontWeight.Medium,
                                color = bodyColor
                            )
                            Text(
                                text = "您有责任在任何时候都安全操控车辆或注意周围环境。驾驶、骑行或行走时分心容易引发事故，致使您或他人死亡或重伤，还会导致财产损失。请仅在不影响安全且注意路况的前提下使用胶囊导航与悬浮提示功能。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "尽管灵动胶囊悬浮在屏幕顶部可减少切换应用的操作，但即使眼睛仍看着道路，将注意力转向驾驶之外的事情时依然会分心。因此，务必将注意力全部集中于路况上。如有必要，请将车停到安全的位置之后再操作手机或调整设置。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "此外，您还需遵守所有当地行车和交通法规。一些地区可能会限制您在驾车时操作移动设备。请在驾车之前了解当地法律并时刻遵守这些法律。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "在车内使用手机导航时，请将设备稳妥固定在合适位置（务必使用合规车载支架），确保其不会让您分心，不会妨碍您观察路况，不会干扰方向盘、脚踏板或其他控件。请勿将未固定的设备放在仪表盘上或其他地方，也不要将设备放在任何安全气囊的前方或上方。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "Shizuku 增强、WRITE_SECURE_SETTINGS 与默认数字助理保活等高级选项均为按需开启项，使用高德、腾讯、百度地图接口时的 API Key 由用户自行申请并仅保存在本机。请根据自身设备情况谨慎启用。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "重要免责声明：本应用遵循 MagicCapsule 自定义非商用许可协议（Non-Commercial License），仅供个人免费学习与非商业使用，严禁任何商业用途与付费倒卖；软件按「原样（AS IS）」提供，不附带任何明示或默示担保。胶囊导航、360° 罗盘朝向及通知提示均仅作辅助参考，不替代实际交通标志与路况判断；因违规驾驶、行驶中分心操作设备、第三方地图数据误差或不当使用本应用所导致的一切人身伤亡、交通事故或财产损失，均由使用者自行承担全部责任。",
                                style = bodyStyle,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        else -> {
                            Text(
                                text = "更新版本：v${CapsuleConfig.CURRENT_POLICY_VERSION}（2026-12）",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "「灵动胶囊助手」（MagicCapsule）是一款完全免费的本地通知镜像、媒体控制、智能提码与导航辅助工具，采用 MagicCapsule 自定义非商用许可协议（Non-Commercial License），唯一官方发布地址为 GitHub（${CapsuleConfig.GITHUB_REPO_URL}）。未经作者（Oyama-Mahiro）书面授权，严禁任何形式的商业用途、付费打包倒卖（含闲鱼/淘宝/拼多多/付费群等）或换皮分发；若您系付费购买所得，请立即向购买渠道申请退款并举报倒卖商家。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "本应用依据设备环境自动适配荣耀 MagicOS 原生灵动胶囊、vivo OriginOS SuperX、小米 HyperOS 焦点通知及通用悬浮胶囊。由于各厂商系统更新可能调整底层接口，部分增强特性不保证在所有系统版本永久有效。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                            Text(
                                text = "所有权限均遵循按需申请原则，您可随时在系统设置中撤回任意权限，或卸载本应用彻底清除全部本地配置与缓存。继续使用本应用即表示您已阅读并知晓上述《数据声明》与《安全信息》。",
                                style = bodyStyle,
                                color = bodyColor
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenGithub,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("查看 GitHub 源码")
                        }
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("我知道了")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OnboardingPage(
    hasPostNotifications: Boolean,
    hasNotificationAccess: Boolean,
    hasLocationPermission: Boolean,
    hasOverlayPermission: Boolean,
    hasAccessibilityEnabled: Boolean,
    hasWriteSecureSettings: Boolean,
    shizukuGranted: Boolean,
    isIgnoringBatteryOpt: Boolean,
    isFrameworkSupported: Boolean,
    showLaunchSplash: Boolean,
    onSelectLaunchSplash: (Boolean) -> Unit,
    onRequestPostNotifications: () -> Unit,
    onOpenNotifAccess: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onRequestShizuku: () -> Unit,
    onRequestBatteryOpt: () -> Unit,
    onOpenGithub: () -> Unit,
    onRefreshStatus: () -> Unit,
    onComplete: () -> Unit
) {
    var agreedNotice by remember { mutableStateOf(false) }
    var dialogTab by remember { mutableStateOf<Int?>(null) }

    dialogTab?.let { tab ->
        LegalPolicyDialog(
            initialTab = tab,
            onOpenGithub = onOpenGithub,
            onDismiss = { dialogTab = null }
        )
    }

    Column(
        modifier = Modifier
            .widthIn(max = 600.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 品牌欢迎头部
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PixelIconBadge(
                iconRes = R.drawable.ic_px_home_filled,
                badgeSizeDp = 50,
                iconSizeDp = 26,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "欢迎使用 灵动胶囊助手",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isFrameworkSupported) {
                        "已检测到荣耀 framework-magic 接口 · 开始前请了解权限与信息用途"
                    } else {
                        "多品牌灵动胶囊与顶层横幅工具 · 开始前请了解权限与信息用途"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 免费与防倒卖置顶声明卡片（贴脸防倒卖）
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_px_info),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "免费与防倒卖声明（严禁商用）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
                Text(
                    text = "本软件完全免费，唯一官方发布地址为 GitHub（Oyama-Mahiro-onimai/MagicCapsule）。如果您是在闲鱼、淘宝、拼多多、付费群或第三方收费渠道花钱购买的，请立刻申请退款并举报倒卖商家！",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    text = "本项目采用自定义非商用许可协议（Non-Commercial License），未经作者书面授权严禁任何商业用途、付费打包倒卖或换皮分发。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f)
                )
                OutlinedButton(
                    onClick = onOpenGithub,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "访问唯一官方 GitHub 仓库",
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 显著安全警示与免责通告卡片（高对比度置顶提示）
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_px_shield),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "重要安全警示与免责通告（使用前必读）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                Text(
                    text = "务必安全驾驶与出行，遵守所有交通法规，时刻注意路况，切勿在行驶中分心操作手机！",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = "• 胶囊导航、360° 罗盘及悬浮提示仅为辅助参考，以实际路况和交通标志为准；车内使用请务必使用合规支架固定，切勿放置于安全气囊前方或上方。\n" +
                        "• 本软件遵循自定义非商用许可协议（严禁商用与倒卖），按「原样（AS IS）」提供，不对任何因分心驾驶、违反交规或第三方接口误差导致的人身伤亡或财产损失承担责任。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.92f)
                )
                OutlinedButton(
                    onClick = { dialogTab = 2 },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "阅读完整《安全信息》",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 信息收集与隐私说明卡片
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusIconRow(
                    iconRes = R.drawable.ic_px_shield,
                    text = "为何收集/读取信息与隐私承诺（公开开源）",
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "• 本地渲染优先：通知正文、应用列表、专辑封面与系统状态仅在本机内存中实时渲染，无自建云端服务器、无广告统计 SDK、不收集用户画像。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "• 定位与罗盘按需使用：仅在主动开启「胶囊导航」时读取 GPS 与指南针计算 360° 朝向和路线；息屏即注销传感器，到达或结束立即删除本地路线缓存。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "• 按需直连外部接口：仅在开启 LRC 歌词（查询公开词库）或发起胶囊导航（请求您选定的地图路线）时联网，绝不附带个人身份标识。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "• 无障碍零读屏：已显式声明 canRetrieveWindowContent=false，绝不读取屏幕文字或密码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { dialogTab = 1 },
                        modifier = Modifier.weight(1f)
                    ) { Text("数据声明") }
                    OutlinedButton(
                        onClick = { dialogTab = 2 },
                        modifier = Modifier.weight(1f)
                    ) { Text("安全信息") }
                    OutlinedButton(
                        onClick = { dialogTab = 0 },
                        modifier = Modifier.weight(1f)
                    ) { Text("用户协议") }
                }
            }
        }

        // 以后冷启动开屏显示模式选择（首次默认方案 A，用户可自由切换 A / B）
        ThemedSettingsCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusIconRow(
                    iconRes = R.drawable.ic_px_tune,
                    text = "以后冷启动时的开屏显示方式（可随时在设置中修改）",
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "首次打开已默认展示品牌开屏（方案 A），你可以决定以后每次打开应用是否保留开屏过渡：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = showLaunchSplash,
                        onClick = { onSelectLaunchSplash(true) },
                        label = { Text("方案 A：显示品牌开屏") }
                    )
                    FilterChip(
                        selected = !showLaunchSplash,
                        onClick = { onSelectLaunchSplash(false) },
                        label = { Text("方案 B：直达主页") }
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("开屏权限申请与用途说明", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = onRefreshStatus) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_px_refresh),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text("刷新状态")
            }
        }

        PermissionGuideCard(
            iconRes = R.drawable.ic_px_notifications_filled,
            title = "1. 发送通知权限（必需）",
            purpose = "为何申请：用于向状态栏推送灵动胶囊与展开交互卡片，是本应用核心显示链路的基础权限。",
            granted = hasPostNotifications,
            actionText = "立即授权",
            onAction = onRequestPostNotifications
        )

        PermissionGuideCard(
            iconRes = R.drawable.ic_px_notifications,
            title = "2. 通知使用权（核心推荐）",
            purpose = "为何申请：用于本地读取微信/QQ/音乐等通知正文、专辑封面与播放进度，并将原通知按钮透传到胶囊与横幅。",
            granted = hasNotificationAccess,
            actionText = "前往开启",
            onAction = onOpenNotifAccess
        )

        PermissionGuideCard(
            iconRes = R.drawable.ic_px_tune,
            title = "3. 位置权限（胶囊导航按需）",
            purpose = "为何申请：仅在启动胶囊导航时获取起点并实时比对本地路线缓存；息屏自动释放 GPS 与指南针，结束导航即删缓存。",
            granted = hasLocationPermission,
            actionText = "立即授权",
            onAction = onRequestLocationPermission
        )

        PermissionGuideCard(
            iconRes = R.drawable.ic_px_apps,
            title = "4. 悬浮窗权限（全机型通用按需）",
            purpose = "为何申请：用于在非荣耀机型或通用模式下于应用外绘制可收起迷你胶囊与自定义悬浮横幅。",
            granted = hasOverlayPermission,
            actionText = "前往开启",
            onAction = onOpenOverlaySettings
        )

        PermissionGuideCard(
            iconRes = R.drawable.ic_px_apps,
            title = "5. 无障碍顶层横幅服务（可选）",
            purpose = "为何申请：仅用于在系统原生横幅上方绘制自定义顶层横幅（支持左右滑掉与按钮交互）；已禁用窗口内容读取。",
            granted = hasAccessibilityEnabled,
            actionText = "前往开启",
            onAction = onOpenAccessibility
        )

        PermissionGuideCard(
            iconRes = R.drawable.ic_px_shield,
            title = "6. Shizuku 增强授权（可选）",
            purpose = "为何申请：用于可选授予 WRITE_SECURE_SETTINGS（屏蔽重复系统横幅）、只读查询温控/Doze 状态与酷狗桌面锁词。",
            granted = shizukuGranted || hasWriteSecureSettings,
            grantedLabel = if (hasWriteSecureSettings) "权限已就绪" else "已授权",
            actionText = "申请 Shizuku",
            onAction = onRequestShizuku
        )

        PermissionGuideCard(
            iconRes = R.drawable.ic_px_battery,
            title = "7. 忽略电池优化（建议）",
            purpose = "为何申请：防止系统休眠误杀后台进程导致通知监听断开；本应用息屏自动释放传感器并降频以控制耗电。",
            granted = isIgnoringBatteryOpt,
            actionText = "去设置",
            onAction = onRequestBatteryOpt
        )

        // GitHub 开源仓库入口
        OutlinedButton(
            onClick = onOpenGithub,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_px_info),
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text("GitHub 开源仓库 · Oyama-Mahiro-onimai/MagicCapsule")
        }

        Spacer(Modifier.height(2.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = agreedNotice,
                onCheckedChange = { agreedNotice = it }
            )
            Text(
                text = "我已阅读并同意《数据声明》《安全信息》与《用户协议》，充分知晓出行安全警示、免责通告及权限用途",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        if (!hasPostNotifications) {
            Text(
                text = "提示：建议先授予「发送通知权限」，否则无法弹出灵动胶囊（也可先勾选协议进入应用预览设置）。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        Button(
            onClick = onComplete,
            enabled = agreedNotice,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_px_check_circle),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text("同意并进入灵动胶囊助手")
        }
    }
}

@Composable
private fun PermissionGuideCard(
    iconRes: Int,
    title: String,
    purpose: String,
    granted: Boolean,
    grantedLabel: String = "已授权",
    actionText: String,
    onAction: () -> Unit
) {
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
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(id = iconRes),
                        contentDescription = null,
                        tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (granted) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Text(
                        text = if (granted) grantedLabel else "未授权",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (granted) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(
                text = purpose,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!granted) {
                OutlinedButton(
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(actionText)
                }
            }
        }
    }
}

/**
 * 贴脸防倒卖与非商用声明弹窗（升级或首次进入主页时展示一次）
 */
@Composable
fun AntiResaleNoticeDialog(
    onOpenGithub: () -> Unit,
    onAcknowledge: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {},
        icon = {
            Icon(
                painter = painterResource(id = R.drawable.ic_px_shield),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = "免费与防倒卖声明",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "「灵动胶囊助手（MagicCapsule）」完全免费，唯一官方发布地址为：",
                    style = MaterialTheme.typography.bodyMedium
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = CapsuleConfig.GITHUB_REPO_URL,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                Text(
                    text = "如果您是在闲鱼、淘宝、拼多多、付费群或第三方收费渠道花钱购买的，说明您被倒卖党坑了，请立刻申请退款并举报商家！",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    text = "本软件采用自定义非商用许可协议（Non-Commercial License），未经作者（Oyama-Mahiro）书面授权，严禁任何商业用途、付费打包倒卖或换皮分发。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onOpenGithub) {
                Text("访问官方 GitHub")
            }
        },
        confirmButton = {
            Button(onClick = onAcknowledge) {
                Text("我知道了（免费正版）")
            }
        }
    )
}
