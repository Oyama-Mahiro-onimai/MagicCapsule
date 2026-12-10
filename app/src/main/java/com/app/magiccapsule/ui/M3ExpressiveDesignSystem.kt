package com.app.magiccapsule.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Shapes
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.magiccapsule.R
import com.app.magiccapsule.model.CapsuleConfig

/**
 * 全局全场景视觉风格上下文：
 * 联动主界面、全部二级设置页、弹窗、顶部栏、底部导航栏以及悬浮窗大卡片/迷你胶囊/小圆点/快捷菜单。
 */
data class LiquidGlassParams(
    val opacityPercent: Int = 78,
    val bevelDp: Int = 14,
    val specularPercent: Int = 120,
    val solidNavBar: Boolean = false,
    val blurRadiusDp: Int = 32,
    val dispersionPercent: Int = 135
) {
    val alphaFraction: Float get() = opacityPercent.coerceIn(0, 100) / 100f
    val specularBoost: Float get() = specularPercent.coerceIn(0, 250) / 100f
    val dispersionBoost: Float get() = dispersionPercent.coerceIn(0, 250) / 100f
}

val LocalAppVisualStyle = staticCompositionLocalOf { CapsuleConfig.VISUAL_STYLE_MD3_EXPRESSIVE }
val LocalLiquidGlassParams = staticCompositionLocalOf { LiquidGlassParams() }

/**
 * Material 3 Expressive 动效物理 Token
 */
object ExpressiveMotion {
    fun <T> fastSpatial() = spring<T>(
        dampingRatio = 0.72f,
        stiffness = Spring.StiffnessMedium
    )

    fun <T> defaultSpatial() = spring<T>(
        dampingRatio = 0.78f,
        stiffness = Spring.StiffnessMediumLow
    )

    fun <T> bouncyPill() = spring<T>(
        dampingRatio = 0.62f,
        stiffness = Spring.StiffnessMedium
    )
}

val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(34.dp)
)

val LiquidGlassShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(18.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

val ClassicCleanShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

val HyperNeonShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(16.dp)
)

val ExpressiveTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.ExtraBold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.ExtraBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.ExtraBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.25).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.15.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.2.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp
    )
)

val ClassicTypography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 36.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 24.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.5.sp, lineHeight = 21.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 19.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.5.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp)
)

private val LiquidGlassDarkColorScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF00263B),
    primaryContainer = Color(0xFF0C4A6E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = Color(0xFF7DD3FC),
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF16324A),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = Color(0xFFA5B4FC),
    onTertiary = Color(0xFF1E1B4B),
    tertiaryContainer = Color(0xFF28275A),
    onTertiaryContainer = Color(0xFFE0E7FF),
    background = Color(0xFF070D19),
    onBackground = Color(0xFFF0F9FF),
    surface = Color(0xFF0B1424),
    onSurface = Color(0xFFF0F9FF),
    surfaceVariant = Color(0xFF15243A),
    onSurfaceVariant = Color(0xFF9FB8D1),
    surfaceContainerLowest = Color(0xFF070D19),
    surfaceContainerLow = Color(0xFF0F1B2E),
    surfaceContainer = Color(0xFF132238),
    surfaceContainerHigh = Color(0xFF1A2D47),
    surfaceContainerHighest = Color(0xFF223857),
    outline = Color(0xFF3A5576),
    outlineVariant = Color(0xFF28405C)
)

private val LiquidGlassLightColorScheme = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6F1FF),
    onPrimaryContainer = Color(0xFF002E4A),
    secondary = Color(0xFF0369A1),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF082F49),
    tertiary = Color(0xFF4F46E5),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE0E7FF),
    onTertiaryContainer = Color(0xFF1E1B4B),
    background = Color(0xFFF0F7FF),
    onBackground = Color(0xFF0C1A2B),
    surface = Color(0xFFF5FAFF),
    onSurface = Color(0xFF0C1A2B),
    surfaceVariant = Color(0xFFE1EFFB),
    onSurfaceVariant = Color(0xFF465F7A),
    surfaceContainerLowest = Color(0xFFF0F7FF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEBF5FF),
    surfaceContainerHigh = Color(0xFFE1EFFD),
    surfaceContainerHighest = Color(0xFFD6E9FA),
    outline = Color(0xFF7CA0C4),
    outlineVariant = Color(0xFFBBD6EE)
)

private val HyperNeonDarkColorScheme = darkColorScheme(
    primary = Color(0xFFC084FC),
    onPrimary = Color(0xFF2A004F),
    primaryContainer = Color(0xFF4C1D95),
    onPrimaryContainer = Color(0xFFF3E8FF),
    secondary = Color(0xFF22D3EE),
    onSecondary = Color(0xFF00323B),
    secondaryContainer = Color(0xFF164E63),
    onSecondaryContainer = Color(0xFFCFFAFE),
    tertiary = Color(0xFFF472B6),
    onTertiary = Color(0xFF4A042E),
    tertiaryContainer = Color(0xFF701A4B),
    onTertiaryContainer = Color(0xFFFCE7F3),
    background = Color(0xFF06050D),
    onBackground = Color(0xFFF8F5FF),
    surface = Color(0xFF0C0A17),
    onSurface = Color(0xFFF8F5FF),
    surfaceVariant = Color(0xFF1A1530),
    onSurfaceVariant = Color(0xFFB7A9D6),
    surfaceContainerLowest = Color(0xFF06050D),
    surfaceContainerLow = Color(0xFF110D21),
    surfaceContainer = Color(0xFF17122B),
    surfaceContainerHigh = Color(0xFF20193B),
    surfaceContainerHighest = Color(0xFF2B214D),
    outline = Color(0xFF6D4CA8),
    outlineVariant = Color(0xFF3E2C66)
)

private val HyperNeonLightColorScheme = lightColorScheme(
    primary = Color(0xFF7C3AED),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEDE9FE),
    onPrimaryContainer = Color(0xFF2E1065),
    secondary = Color(0xFF0891B2),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFFAFE),
    onSecondaryContainer = Color(0xFF164E63),
    tertiary = Color(0xFFDB2777),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFCE7F3),
    onTertiaryContainer = Color(0xFF500724),
    background = Color(0xFFF7F4FF),
    onBackground = Color(0xFF161026),
    surface = Color(0xFFFAF8FF),
    onSurface = Color(0xFF161026),
    surfaceVariant = Color(0xFFECE6FA),
    onSurfaceVariant = Color(0xFF554778),
    surfaceContainerLowest = Color(0xFFF7F4FF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF1ECFD),
    surfaceContainerHigh = Color(0xFFE7DFFA),
    surfaceContainerHighest = Color(0xFFDDD1F7),
    outline = Color(0xFF8B6FD1),
    outlineVariant = Color(0xFFCBBBF2)
)

@Composable
fun MagicCapsuleAppTheme(
    visualStyle: String,
    liquidGlassParams: LiquidGlassParams = LiquidGlassParams(),
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when (visualStyle) {
        CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS ->
            if (darkTheme) LiquidGlassDarkColorScheme else LiquidGlassLightColorScheme
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON ->
            if (darkTheme) HyperNeonDarkColorScheme else HyperNeonLightColorScheme
        else ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    val shapes = when (visualStyle) {
        CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> LiquidGlassShapes
        CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> ClassicCleanShapes
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> HyperNeonShapes
        else -> ExpressiveShapes
    }
    val typography = when (visualStyle) {
        CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> ClassicTypography
        else -> ExpressiveTypography
    }
    CompositionLocalProvider(
        LocalAppVisualStyle provides visualStyle,
        LocalLiquidGlassParams provides liquidGlassParams
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = shapes,
            typography = typography,
            content = content
        )
    }
}

fun visualStyleBadgeLabel(style: String): String = when (style) {
    CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> "Liquid Glass"
    CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> "Classic"
    CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> "Cyber Neon"
    else -> "M3 Expressive"
}

/**
 * M3 Expressive SegmentedListItem 圆角助手：
 * 首项上圆下微圆、中间全微圆、末项上微圆下大圆、单项全大圆
 */
fun expressiveSegmentedShape(index: Int, count: Int): Shape {
    val outer = 24.dp
    val inner = 6.dp
    return when {
        count <= 1 -> RoundedCornerShape(outer)
        index == 0 -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        index == count - 1 -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
        else -> RoundedCornerShape(inner)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun M3ExpressiveTopAppBar(
    title: String,
    isSubPage: Boolean,
    badgeText: String? = null,
    onBack: () -> Unit
) {
    val style = LocalAppVisualStyle.current
    val backShape = when (style) {
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> RoundedCornerShape(10.dp)
        CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> RoundedCornerShape(12.dp)
        else -> CircleShape
    }
    val backBorder = when (style) {
        CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f))
        else -> null
    }
    TopAppBar(
        windowInsets = WindowInsets.statusBars,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            titleContentColor = MaterialTheme.colorScheme.onSurface
        ),
        navigationIcon = {
            if (isSubPage) {
                val isGlassTop = style == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS
                val topGlassParams = LocalLiquidGlassParams.current
                Surface(
                    onClick = onBack,
                    shape = backShape,
                    color = if (isGlassTop) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = if (isGlassTop) null else backBorder,
                    modifier = Modifier
                        .padding(start = 12.dp, end = 6.dp)
                        .size(40.dp)
                        .then(
                            if (isGlassTop) {
                                Modifier
                                    .clip(backShape)
                                    .liquidGlassBackground(
                                        tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = topGlassParams.alphaFraction),
                                        accentColor = MaterialTheme.colorScheme.primary,
                                        cornerRadius = 20.dp,
                                        bevelWidth = 8.dp,
                                        specularBoost = topGlassParams.specularBoost
                                    )
                            } else Modifier
                        )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_px_arrow_back),
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    style = if (isSubPage) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isSubPage && !badgeText.isNullOrBlank()) {
                    val badgeShape = if (style == CapsuleConfig.VISUAL_STYLE_HYPER_NEON) {
                        RoundedCornerShape(8.dp)
                    } else {
                        RoundedCornerShape(50)
                    }
                    Surface(
                        shape = badgeShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = if (style == CapsuleConfig.VISUAL_STYLE_HYPER_NEON) {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                        } else null
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    )
}

/**
 * 全局自适应底部导航栏：
 * - MD3 Expressive：悬浮大药丸 + 弹簧形变激活指示器
 * - Liquid Glass：液态玻璃半透浮岛 + 高光微边框
 * - Classic Clean：经典贴底 Material 3 NavigationBar（保留传统熟悉手感）
 * - Hyper Neon：极客霓虹切角浮岛 + 主色描边光晕
 */
@Composable
fun M3ExpressiveFloatingNavBar(
    currentTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
    onPillPositioned: ((Rect) -> Unit)? = null
) {
    val style = LocalAppVisualStyle.current
    if (style == CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN) {
        NavigationBar(
            modifier = modifier,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 3.dp
        ) {
            MainTab.entries.forEach { tab ->
                val selected = currentTab == tab
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectTab(tab) },
                    icon = {
                        Icon(
                            painter = painterResource(
                                id = if (selected) tab.selectedIconRes else tab.iconRes
                            ),
                            contentDescription = tab.title,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    label = {
                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                )
            }
        }
        return
    }

    val containerShape = when (style) {
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> RoundedCornerShape(16.dp)
        CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> RoundedCornerShape(30.dp)
        else -> RoundedCornerShape(32.dp)
    }
    val containerBorder = when (style) {
        CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
        )
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> BorderStroke(
            1.2.dp,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        )
        else -> null
    }
    val containerColor = when (style) {
        CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

    val isLiquidGlass = style == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS
    val tabs = MainTab.entries
    val tabCount = tabs.size.coerceAtLeast(1)
    val selectedIdx = tabs.indexOf(currentTab).coerceAtLeast(0)
    var barSize by remember { mutableStateOf(IntSize.Zero) }
    var isDraggingDroplet by remember { mutableStateOf(false) }
    var dragFingerX by remember { mutableFloatStateOf(-1f) }

    val barW = barSize.width.toFloat().coerceAtLeast(1f)
    val barH = barSize.height.toFloat().coerceAtLeast(1f)
    val slotW = barW / tabCount
    val targetCenterX = slotW * (selectedIdx + 0.5f)
    val clampedDragX = if (dragFingerX >= 0f) dragFingerX.coerceIn(slotW * 0.45f, barW - slotW * 0.45f) else targetCenterX

    val dropletCenterX by animateFloatAsState(
        targetValue = if (isDraggingDroplet) clampedDragX else targetCenterX,
        animationSpec = if (isDraggingDroplet) {
            spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessHigh)
        } else {
            spring(dampingRatio = 0.66f, stiffness = 360f)
        },
        label = "dropletCenterX"
    )
    val dragExpand by animateFloatAsState(
        targetValue = if (isDraggingDroplet) 1f else 0f,
        animationSpec = ExpressiveMotion.bouncyPill(),
        label = "dropletExpand"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        val glassParams = LocalLiquidGlassParams.current
        val navGlassAlpha = if (glassParams.solidNavBar) {
            maxOf(glassParams.alphaFraction, 0.88f)
        } else {
            glassParams.alphaFraction
        }
        val glassNavMod = if (isLiquidGlass) {
            Modifier
                .fillMaxWidth()
                .clip(containerShape)
                .liquidGlassBackground(
                    tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = navGlassAlpha),
                    accentColor = MaterialTheme.colorScheme.primary,
                    cornerRadius = 30.dp,
                    bevelWidth = glassParams.bevelDp.dp,
                    specularBoost = glassParams.specularBoost * 0.85f,
                    dispersionBoost = glassParams.dispersionBoost
                )
        } else {
            Modifier.fillMaxWidth()
        }
        val navContainer: @Composable (@Composable () -> Unit) -> Unit = { inner ->
            if (isLiquidGlass) {
                // 纯净无阴影 Box 容器，并向背景折射层精确上报真实胶囊坐标（零边距偏差）
                Box(
                    modifier = glassNavMod.then(
                        if (onPillPositioned != null) {
                            Modifier.onGloballyPositioned { onPillPositioned(it.boundsInRoot()) }
                        } else Modifier
                    )
                ) { inner() }
            } else {
                Surface(
                    shape = containerShape,
                    color = containerColor,
                    border = containerBorder,
                    tonalElevation = 6.dp,
                    shadowElevation = if (style == CapsuleConfig.VISUAL_STYLE_HYPER_NEON) 8.dp else 6.dp,
                    modifier = glassNavMod
                ) { inner() }
            }
        }
        navContainer {
            val baseHalfW = (slotW * 0.44f).coerceAtLeast(24f)
            val baseHalfH = (barH * 0.42f).coerceAtLeast(18f)
            val lensHalfW = baseHalfW * (1f + 0.14f * dragExpand)
            val lensHalfH = baseHalfH * (1f + 0.14f * dragExpand)
            val refractionLensMod = if (isLiquidGlass) {
                Modifier
                    .onSizeChanged { barSize = it }
                    .pointerInput(tabCount, barSize) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            isDraggingDroplet = true
                            dragFingerX = down.position.x
                            var lastX = down.position.x
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    lastX = change.position.x
                                    break
                                }
                                lastX = change.position.x
                                dragFingerX = lastX
                                change.consume()
                            }
                            isDraggingDroplet = false
                            val targetIdx = ((lastX / w) * tabCount).toInt().coerceIn(0, tabCount - 1)
                            onSelectTab(tabs[targetIdx])
                        }
                    }
                    .liquidDropletRefractionLens(
                        enabled = barSize.width > 0 && barSize.height > 0,
                        widthPx = barW,
                        heightPx = barH,
                        lensCenterX = dropletCenterX,
                        lensCenterY = barH * 0.5f,
                        lensHalfWidth = lensHalfW,
                        lensHalfHeight = lensHalfH,
                        lensRadius = lensHalfH,
                        bevelPx = (minOf(lensHalfW, lensHalfH) * 0.52f).coerceIn(14f, 36f),
                        refractionPx = (11f + 11f * dragExpand) * glassParams.dispersionBoost,
                        dispersionPx = (3.6f + 5.2f * dragExpand) * glassParams.dispersionBoost,
                        zoomFactor = 0.06f + 0.09f * dragExpand,
                        specularBoost = glassParams.specularBoost * (1.0f + 0.25f * dragExpand),
                        tintColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        accentColor = MaterialTheme.colorScheme.primary
                    )
            } else {
                Modifier
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(refractionLensMod)
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    val selected = currentTab == tab
                    val pillBg by animateColorAsState(
                        targetValue = when {
                            // 液态玻璃模式完全交由 AGSL 实时折射液滴负责高亮指示，绝不再叠加多余底层蓝药丸导致左右露出月牙重影
                            isLiquidGlass -> Color.Transparent
                            selected -> MaterialTheme.colorScheme.primaryContainer
                            else -> Color.Transparent
                        },
                        animationSpec = ExpressiveMotion.fastSpatial(),
                        label = "navPillBg"
                    )
                    val contentTint by animateColorAsState(
                        targetValue = if (selected) {
                            if (isLiquidGlass) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = ExpressiveMotion.fastSpatial(),
                        label = "navTint"
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.08f else 0.96f,
                        animationSpec = ExpressiveMotion.bouncyPill(),
                        label = "navScale"
                    )
                    val targetCorner = when (style) {
                        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> if (selected) 11.dp else 8.dp
                        else -> if (selected) 24.dp else 16.dp
                    }
                    val cornerRadius by animateDpAsState(
                        targetValue = targetCorner,
                        animationSpec = ExpressiveMotion.bouncyPill(),
                        label = "navCorner"
                    )
                    val interactionSource = remember { MutableInteractionSource() }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(cornerRadius))
                            .background(pillBg)
                            .then(
                                if (isLiquidGlass) Modifier else Modifier.clickable(
                                    interactionSource = interactionSource,
                                    indication = null
                                ) { onSelectTab(tab) }
                            )
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                painter = painterResource(
                                    id = if (selected) tab.selectedIconRes else tab.iconRes
                                ),
                                contentDescription = tab.title,
                                tint = contentTint,
                                modifier = Modifier
                                    .size(22.dp)
                                    .scale(iconScale)
                            )
                            Text(
                                text = tab.title,
                                style = if (selected) {
                                    MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold)
                                } else {
                                    MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium)
                                },
                                color = contentTint,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 全局全场景外观风格切换卡片（2x2 可视化卡片）：
 * 实时同步主界面、所有二级页、导航栏以及悬浮大卡片/迷你胶囊/小圆点/快捷菜单。
 */
@Composable
fun GlobalVisualStylePickerCard(
    currentStyle: String,
    onSelectStyle: (String) -> Unit,
    liquidGlassOpacityPercent: Int = 78,
    liquidGlassBevelDp: Int = 14,
    liquidGlassSpecularPercent: Int = 120,
    liquidGlassSolidNavBar: Boolean = false,
    liquidGlassBlurRadiusDp: Int = 32,
    liquidGlassDispersionPercent: Int = 135,
    onToggleLiquidGlassSolidNavBar: ((Boolean) -> Unit)? = null,
    onUpdateLiquidGlassStrength: ((blurRadiusDp: Int, dispersionPercent: Int) -> Unit)? = null,
    onUpdateLiquidGlass: ((opacity: Int, bevelDp: Int, specularPercent: Int) -> Unit)? = null
) {
    val activeStyle = LocalAppVisualStyle.current
    val glassParams = LocalLiquidGlassParams.current
    val outerShape = when (activeStyle) {
        CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> RoundedCornerShape(14.dp)
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> RoundedCornerShape(12.dp)
        else -> RoundedCornerShape(24.dp)
    }
    val outerBorder = when (activeStyle) {
        CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
        else -> null
    }
    val pickerGlassMod = if (activeStyle == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS) {
        Modifier
            .fillMaxWidth()
            .clip(outerShape)
            .liquidGlassRefractingCard(
                tintColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = glassParams.alphaFraction),
                accentColor = MaterialTheme.colorScheme.primary,
                cornerRadius = 24.dp,
                bevelWidth = glassParams.bevelDp.dp,
                specularBoost = glassParams.specularBoost,
                dispersionBoost = glassParams.dispersionBoost
            )
    } else {
        Modifier.fillMaxWidth()
    }
    Surface(
        shape = outerShape,
        color = if (activeStyle == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (activeStyle == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS) null else outerBorder,
        tonalElevation = if (activeStyle == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS) 0.dp else 2.dp,
        modifier = pickerGlassMod
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "全局外观风格（全场景联动）",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "同时生效于应用全页面、底栏与悬浮大卡片/迷你胶囊/小圆点",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            val rows = CapsuleConfig.ALL_VISUAL_STYLES.chunked(2)
            rows.forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { (styleKey, title, desc) ->
                        val selected = currentStyle == styleKey
                        val previewColors = when (styleKey) {
                            CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> listOf(Color(0xFF0C4A6E), Color(0xFF38BDF8))
                            CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> listOf(Color(0xFF334155), Color(0xFF34D399))
                            CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> listOf(Color(0xFF4C1D95), Color(0xFF22D3EE))
                            else -> listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
                        }
                        val tileShape = when (styleKey) {
                            CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> RoundedCornerShape(12.dp)
                            CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> RoundedCornerShape(10.dp)
                            else -> RoundedCornerShape(18.dp)
                        }
                        Surface(
                            onClick = { onSelectStyle(styleKey) },
                            shape = tileShape,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                width = if (selected) 1.8.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                }
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier.padding(11.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp, 14.dp)
                                            .clip(
                                                if (styleKey == CapsuleConfig.VISUAL_STYLE_HYPER_NEON) {
                                                    RoundedCornerShape(4.dp)
                                                } else {
                                                    RoundedCornerShape(50)
                                                }
                                            )
                                            .background(Brush.horizontalGradient(previewColors))
                                            .border(
                                                0.8.dp,
                                                Color.White.copy(alpha = 0.45f),
                                                if (styleKey == CapsuleConfig.VISUAL_STYLE_HYPER_NEON) {
                                                    RoundedCornerShape(4.dp)
                                                } else {
                                                    RoundedCornerShape(50)
                                                }
                                            )
                                    )
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (currentStyle == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS && onUpdateLiquidGlass != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "液态玻璃光学高度自定义",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(
                        onClick = {
                            onUpdateLiquidGlass(78, 14, 120)
                            onUpdateLiquidGlassStrength?.invoke(32, 135)
                        }
                    ) {
                        Text("恢复默认", style = MaterialTheme.typography.labelMedium)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("玻璃不透明度", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = "${liquidGlassOpacityPercent}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = liquidGlassOpacityPercent.toFloat(),
                        onValueChange = { v ->
                            onUpdateLiquidGlass(v.toInt().coerceIn(0, 100), liquidGlassBevelDp, liquidGlassSpecularPercent)
                        },
                        valueRange = 0f..100f
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("边缘折射倒角宽度", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = "${liquidGlassBevelDp}dp",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = liquidGlassBevelDp.toFloat(),
                        onValueChange = { v ->
                            onUpdateLiquidGlass(liquidGlassOpacityPercent, v.toInt().coerceIn(4, 28), liquidGlassSpecularPercent)
                        },
                        valueRange = 4f..28f
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("菲涅尔高光与色散强度", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = "${liquidGlassSpecularPercent}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = liquidGlassSpecularPercent.toFloat(),
                        onValueChange = { v ->
                            onUpdateLiquidGlass(liquidGlassOpacityPercent, liquidGlassBevelDp, v.toInt().coerceIn(0, 250))
                        },
                        valueRange = 0f..250f
                    )
                }

                if (onUpdateLiquidGlassStrength != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("边缘色散与折射总强度", style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = "${liquidGlassDispersionPercent}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = liquidGlassDispersionPercent.toFloat(),
                            onValueChange = { v ->
                                onUpdateLiquidGlassStrength(liquidGlassBlurRadiusDp, v.toInt().coerceIn(0, 250))
                            },
                            valueRange = 0f..250f
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("悬浮窗背景硬件模糊强度", style = MaterialTheme.typography.labelMedium)
                            Text(
                                text = "${liquidGlassBlurRadiusDp}dp",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = liquidGlassBlurRadiusDp.toFloat(),
                            onValueChange = { v ->
                                onUpdateLiquidGlassStrength(v.toInt().coerceIn(0, 60), liquidGlassDispersionPercent)
                            },
                            valueRange = 0f..60f
                        )
                    }
                }

                if (onToggleLiquidGlassSolidNavBar != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("底栏增强不透明（防重叠看不清）", style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = "低透明度下单独提高底栏可读性，同时完整保留液滴折射与边缘色散",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = liquidGlassSolidNavBar,
                            onCheckedChange = onToggleLiquidGlassSolidNavBar
                        )
                    }
                }
            }
        }
    }
}

/**
 * 全局统一风格设置卡片容器：
 * - 液态玻璃模式：启用实时 AGSL 折射 + 三通道 RGB 棱镜色散 + 45° 菲涅尔边缘高光（与底栏液滴同源）
 * - MD3 Expressive / 经典简洁 / 极客霓虹：各自应用对应圆角、容器色与边框
 */
@Composable
fun ThemedSettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val style = LocalAppVisualStyle.current
    val glassParams = LocalLiquidGlassParams.current
    val isGlass = style == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS
    val cardShape = when (style) {
        CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> RoundedCornerShape(14.dp)
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> RoundedCornerShape(12.dp)
        CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> RoundedCornerShape(24.dp)
        else -> RoundedCornerShape(22.dp)
    }
    val cardBorder = when (style) {
        CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> null
        CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.48f))
        CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        else -> null
    }
    val finalMod = if (isGlass) {
        modifier
            .clip(cardShape)
            .liquidGlassRefractingCard(
                tintColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = glassParams.alphaFraction),
                accentColor = MaterialTheme.colorScheme.primary,
                cornerRadius = 24.dp,
                bevelWidth = glassParams.bevelDp.dp,
                specularBoost = glassParams.specularBoost
            )
    } else {
        modifier
    }
    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = if (isGlass) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = cardBorder,
        modifier = finalMod,
        content = content
    )
}
