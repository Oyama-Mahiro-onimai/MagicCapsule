package com.app.magiccapsule.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.app.magiccapsule.service.overlay.LiquidGlassOpticalEngine

/**
 * 实时内容折射液滴 AGSL 着色器（Android 13+ / API 33+）：
 * 直接采样底层真实 UI 纹理 (uniform shader uContent)，在可拖拽/滑动的液态玻璃液滴区域内实时计算：
 * 1. 精确圆角胶囊 SDF 曲面与法线梯度
 * 2. 中心微放大 + 边缘陡峭透镜折射（模拟真实水滴/厚玻璃弯曲底层图标与文字）
 * 3. 三通道 R/G/B 实时色散（红橙与青蓝棱镜边缘分离，拖拽滑过图标时产生真实光学色散）
 * 4. 45° 菲涅尔高光边缘 + 液滴弯月面反光
 */
const val LIQUID_DROPLET_REFRACTION_AGSL: String = """
    uniform shader uContent;
    uniform float2 uResolution;
    uniform float2 uLensCenter;
    uniform float2 uLensHalfSize;
    uniform float uLensRadius;
    uniform float uBevelPx;
    uniform float uRefractionPx;
    uniform float uDispersionPx;
    uniform float uZoomFactor;
    uniform float uSpecularBoost;
    uniform float4 uTintColor;
    uniform float4 uAccentColor;

    float sdRoundRect(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
    }

    half4 main(float2 fragCoord) {
        float2 p = fragCoord - uLensCenter;
        float r = clamp(uLensRadius, 4.0, min(uLensHalfSize.x, uLensHalfSize.y));
        float d = sdRoundRect(p, uLensHalfSize, r);

        // 液滴外部：100% 原样透出底层锐利内容
        if (d > 2.0) {
            return uContent.eval(fragCoord);
        }

        // 液滴柔和抗锯齿边缘遮罩
        float insideMask = 1.0 - smoothstep(-0.9, 1.1, d);
        half4 orig = uContent.eval(fragCoord);
        if (insideMask <= 0.001) {
            return orig;
        }

        // SDF 外法线方向
        float eps = 1.2;
        float2 grad = float2(
            sdRoundRect(p + float2(eps, 0.0), uLensHalfSize, r) - sdRoundRect(p - float2(eps, 0.0), uLensHalfSize, r),
            sdRoundRect(p + float2(0.0, eps), uLensHalfSize, r) - sdRoundRect(p - float2(0.0, eps), uLensHalfSize, r)
        );
        float2 normal = grad / max(length(grad), 0.0001);

        float edgeDepth = max(-d, 0.0);
        float bevel = clamp(uBevelPx, 5.0, min(uLensHalfSize.x, uLensHalfSize.y) * 0.65);
        float rimFactor = 1.0 - smoothstep(0.0, bevel, edgeDepth);
        // 仅在最外围弧面边缘触发弯曲折射与色散，中心内容区域严格为 0（零重影、零色散）
        float bendStrength = pow(rimFactor, 2.0);

        // 1. 中心凸透镜微放大（卡片模式为 0）+ 严格边缘向内折射采样
        float2 zoomedCoord = uLensCenter + p * (1.0 - uZoomFactor * (1.0 - rimFactor * 0.5));
        float2 refractedCoord = zoomedCoord - normal * (uRefractionPx * bendStrength);

        // 2. 严格边缘三通道 RGB 色散（中心 disp == 0.0，绝不糊文字与滑块）
        float disp = uDispersionPx * pow(rimFactor, 2.2);
        float2 rCoord = clamp(refractedCoord + normal * disp, float2(0.0), uResolution - float2(1.0));
        float2 gCoord = clamp(refractedCoord, float2(0.0), uResolution - float2(1.0));
        float2 bCoord = clamp(refractedCoord - normal * disp, float2(0.0), uResolution - float2(1.0));

        half4 sR = uContent.eval(rCoord);
        half4 sG = uContent.eval(gCoord);
        half4 sB = uContent.eval(bCoord);
        float3 refractedRgb = float3(sR.r, sG.g, sB.b);
        float refractedA = max(sG.a, max(sR.a, sB.a));

        // 3. 45° 左上主光 + 右下反光双向菲涅尔高光 + 顶部液滴弯月面反光
        float2 lightDir = normalize(float2(-0.58, -0.81));
        float ndl = max(dot(normal, lightDir), 0.0);
        float counterLight = max(dot(normal, -lightDir), 0.0);

        float2 localUv = p / max(uLensHalfSize, float2(1.0));
        float upperArc = smoothstep(0.35, -0.95, localUv.y) * smoothstep(1.05, 0.15, abs(localUv.x));
        float meniscus = pow(upperArc, 1.8) * 0.20 * uSpecularBoost;

        float outerRim = 1.0 - smoothstep(0.0, 2.4, edgeDepth);
        float specularRim = outerRim * (0.24 + 0.72 * pow(ndl, 1.45) + 0.32 * pow(counterLight, 1.7)) * uSpecularBoost;

        // 边缘棱镜暖金/冰青微光环（匹配真实液态玻璃边界色散光晕）
        float prismShift = normal.x * 0.5 + 0.5;
        float3 rimPrism = mix(float3(1.0, 0.62, 0.25), float3(0.28, 0.72, 1.0), prismShift) *
            outerRim * 0.34 * uSpecularBoost;

        // 轻度玻璃染色混合（保持底层折射图标高度清晰通透）
        float3 glassRgb = mix(refractedRgb, uTintColor.rgb, uTintColor.a * 0.22);
        glassRgb += float3(meniscus);
        glassRgb += rimPrism;
        glassRgb += float3(specularRim);
        glassRgb = clamp(glassRgb, 0.0, 1.0);

        float outA = max(refractedA, clamp(outerRim * 0.45 + meniscus * 0.22, 0.0, 1.0));
        half4 lensColor = half4(glassRgb * outA, outA);
        return mix(orig, lensColor, insideMask);
    }
"""

/**
 * 为底部导航栏或任意容器附加「实时折射液滴透镜」RenderEffect（Android 13+ GPU 实时计算）：
 * 直接对容器内真实绘制的图标与文字进行光学折射、中心微放大与 RGB 棱镜色散。
 */
fun Modifier.liquidDropletRefractionLens(
    enabled: Boolean,
    widthPx: Float,
    heightPx: Float,
    lensCenterX: Float,
    lensCenterY: Float,
    lensHalfWidth: Float,
    lensHalfHeight: Float,
    lensRadius: Float,
    bevelPx: Float = 18f,
    refractionPx: Float,
    dispersionPx: Float,
    zoomFactor: Float,
    specularBoost: Float,
    tintColor: Color,
    accentColor: Color
): Modifier = composed {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || widthPx <= 1f || heightPx <= 1f) {
        return@composed Modifier
    }
    val shader = remember {
        runCatching { RuntimeShader(LIQUID_DROPLET_REFRACTION_AGSL) }.getOrNull()
    } ?: return@composed Modifier

    // 按量化参数缓存 ComposeRenderEffect，静止帧零对象分配、零 GPU 重编译
    val qW = widthPx.toInt()
    val qH = heightPx.toInt()
    val qCx = (lensCenterX * 2f).toInt()
    val qCy = (lensCenterY * 2f).toInt()
    val qHw = (lensHalfWidth * 2f).toInt()
    val qHh = (lensHalfHeight * 2f).toInt()
    val qRef = (refractionPx * 10f).toInt()
    val qDisp = (dispersionPx * 10f).toInt()
    val cachedEffect = remember(shader, qW, qH, qCx, qCy, qHw, qHh, qRef, qDisp, tintColor, accentColor) {
        shader.setFloatUniform("uResolution", widthPx, heightPx)
        shader.setFloatUniform("uLensCenter", lensCenterX, lensCenterY)
        shader.setFloatUniform("uLensHalfSize", lensHalfWidth.coerceAtLeast(8f), lensHalfHeight.coerceAtLeast(8f))
        shader.setFloatUniform("uLensRadius", lensRadius.coerceAtLeast(4f))
        shader.setFloatUniform("uBevelPx", bevelPx.coerceAtLeast(5f))
        shader.setFloatUniform("uRefractionPx", refractionPx)
        shader.setFloatUniform("uDispersionPx", dispersionPx)
        shader.setFloatUniform("uZoomFactor", zoomFactor)
        shader.setFloatUniform("uSpecularBoost", specularBoost)
        shader.setFloatUniform("uTintColor", tintColor.red, tintColor.green, tintColor.blue, tintColor.alpha)
        shader.setFloatUniform("uAccentColor", accentColor.red, accentColor.green, accentColor.blue, 1f)
        RenderEffect.createRuntimeShaderEffect(shader, "uContent").asComposeRenderEffect()
    }

    Modifier.graphicsLayer {
        renderEffect = cachedEffect
    }
}

/**
 * 实时背景穿透折射 + 边缘三通道 RGB 色散 AGSL 着色器（Android 13+ / API 33+）：
 * 挂载在滚动内容层上，对悬浮底栏正后方的真实滚动画面像素 (uContent) 做实时光学计算：
 * - 窗外区域：100% 原样零开销透出，绝不影响页面清晰度
 * - 窗内中心：温和柔焦微放大，真实透出正在滚过的卡片、开关与色块
 * - 窗内边缘倒角带：陡峭物理弧面折射 + 真实三通道 RGB 色散（红橙/青蓝棱镜边缘分离）+ 45° 菲涅尔高光
 */
const val LIQUID_BACKDROP_WINDOW_AGSL: String = """
    uniform shader uContent;
    uniform float2 uResolution;
    uniform float2 uWinCenter;
    uniform float2 uWinHalfSize;
    uniform float uWinRadius;
    uniform float uBevelPx;
    uniform float uRefractionPx;
    uniform float uDispersionPx;
    uniform float uSpecularBoost;

    float sdRoundRect(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
    }

    half4 main(float2 fragCoord) {
        float2 p = fragCoord - uWinCenter;
        float r = clamp(uWinRadius, 4.0, min(uWinHalfSize.x, uWinHalfSize.y));
        float d = sdRoundRect(p, uWinHalfSize, r);

        if (d > 2.0) {
            return uContent.eval(fragCoord);
        }

        float insideMask = 1.0 - smoothstep(-0.8, 1.0, d);
        half4 orig = uContent.eval(fragCoord);
        if (insideMask <= 0.001) {
            return orig;
        }

        float eps = 1.25;
        float2 grad = float2(
            sdRoundRect(p + float2(eps, 0.0), uWinHalfSize, r) - sdRoundRect(p - float2(eps, 0.0), uWinHalfSize, r),
            sdRoundRect(p + float2(0.0, eps), uWinHalfSize, r) - sdRoundRect(p - float2(0.0, eps), uWinHalfSize, r)
        );
        float2 normal = grad / max(length(grad), 0.0001);

        float edgeDepth = max(-d, 0.0);
        float bevel = clamp(uBevelPx, 8.0, min(uWinHalfSize.x, uWinHalfSize.y) * 0.72);
        float rimFactor = 1.0 - smoothstep(0.0, bevel, edgeDepth);
        float bend = pow(rimFactor, 1.75);

        // 实时弯曲采样后方滚动画面（边缘折射强，中心保持平稳通透）
        float2 refractedCoord = fragCoord - normal * (uRefractionPx * bend);

        // 真实三通道 RGB 边缘色散（仅在倒角边缘产生红橙/青蓝分光，中心严格为 0）
        float disp = uDispersionPx * pow(rimFactor, 1.85);
        float2 cR = clamp(refractedCoord + normal * disp, float2(0.0), uResolution - float2(1.0));
        float2 cG = clamp(refractedCoord, float2(0.0), uResolution - float2(1.0));
        float2 cB = clamp(refractedCoord - normal * disp, float2(0.0), uResolution - float2(1.0));

        // 轻量 5-tap 实时微柔焦（让后方文字在玻璃后呈真实磨砂折射感）
        float blurR = 2.6 + 2.2 * rimFactor;
        half4 g0 = uContent.eval(cG);
        half4 g1 = uContent.eval(clamp(cG + float2(blurR, 0.0), float2(0.0), uResolution - float2(1.0)));
        half4 g2 = uContent.eval(clamp(cG - float2(blurR, 0.0), float2(0.0), uResolution - float2(1.0)));
        half4 g3 = uContent.eval(clamp(cG + float2(0.0, blurR), float2(0.0), uResolution - float2(1.0)));
        half4 g4 = uContent.eval(clamp(cG - float2(0.0, blurR), float2(0.0), uResolution - float2(1.0)));
        half4 softG = (g0 * 0.36 + (g1 + g2 + g3 + g4) * 0.16);

        half4 sR = uContent.eval(cR);
        half4 sB = uContent.eval(cB);
        float3 rgb = float3(mix(softG.r, sR.r, 0.75 * rimFactor + 0.25), softG.g, mix(softG.b, sB.b, 0.75 * rimFactor + 0.25));

        // 边缘菲涅尔高光 + 方向性棱镜微彩边
        float2 lightDir = normalize(float2(-0.58, -0.81));
        float ndl = max(dot(normal, lightDir), 0.0);
        float counterLight = max(dot(normal, -lightDir), 0.0);
        float outerRim = 1.0 - smoothstep(0.0, 2.4, edgeDepth);
        float spec = outerRim * (0.20 + 0.65 * pow(ndl, 1.5) + 0.28 * pow(counterLight, 1.8)) * uSpecularBoost;
        float prismShift = normal.x * 0.5 + 0.5;
        float3 prismEdge = mix(float3(1.0, 0.58, 0.22), float3(0.24, 0.74, 1.0), prismShift) *
            outerRim * 0.30 * uSpecularBoost;

        rgb = clamp(rgb + prismEdge + float3(spec), 0.0, 1.0);
        half4 outCol = half4(rgb, 1.0);
        return mix(orig, outCol, insideMask);
    }
"""

fun Modifier.liquidGlassBackdropWindow(
    enabled: Boolean,
    contentWidthPx: Float,
    contentHeightPx: Float,
    windowCenterX: Float,
    windowCenterY: Float,
    windowHalfWidth: Float,
    windowHalfHeight: Float,
    windowRadiusPx: Float,
    bevelPx: Float,
    refractionPx: Float,
    dispersionPx: Float,
    specularBoost: Float
): Modifier = composed {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        contentWidthPx <= 2f || contentHeightPx <= 2f || windowHalfWidth <= 8f || windowHalfHeight <= 8f
    ) {
        return@composed Modifier
    }
    val shader = remember {
        runCatching { RuntimeShader(LIQUID_BACKDROP_WINDOW_AGSL) }.getOrNull()
    } ?: return@composed Modifier

    Modifier.graphicsLayer {
        shader.setFloatUniform("uResolution", contentWidthPx, contentHeightPx)
        shader.setFloatUniform("uWinCenter", windowCenterX, windowCenterY)
        shader.setFloatUniform("uWinHalfSize", windowHalfWidth, windowHalfHeight)
        shader.setFloatUniform("uWinRadius", windowRadiusPx)
        shader.setFloatUniform("uBevelPx", bevelPx.coerceIn(8f, 44f))
        shader.setFloatUniform("uRefractionPx", refractionPx.coerceIn(4f, 28f))
        shader.setFloatUniform("uDispersionPx", dispersionPx.coerceIn(1.5f, 12f))
        shader.setFloatUniform("uSpecularBoost", specularBoost)
        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "uContent").asComposeRenderEffect()
    }
}

/**
 * 全局设置卡片与控件专用的「实时折射液态玻璃」修饰符（Android 13+ RenderEffect 实时计算）：
 * - 在卡片外围弧面倒角区应用与底部液滴选择器同源的 LIQUID_DROPLET_REFRACTION_AGSL 光学折射 + 三通道 RGB 棱镜色散 + 45° 菲涅尔高光
 * - 中心文字与开关区域采用温和零畸变参数，兼顾通透液态玻璃立体感与 100% 清晰可读性
 * - Android 12 自动平滑降级为 liquidGlassBackground
 */
fun Modifier.liquidGlassRefractingCard(
    tintColor: Color,
    accentColor: Color,
    cornerRadius: Dp = 24.dp,
    bevelWidth: Dp = 14.dp,
    specularBoost: Float = 1.2f,
    dispersionBoost: Float = 1.35f
): Modifier = liquidGlassBackground(
    // 性能优化：滚动列表内静态卡片统一走单 Pass 零离屏 FBO 的 liquidGlassBackground，
    // 避免同屏 10+ 张卡片叠加二次 AGSL RenderEffect 离屏纹理导致 GPU 过热与 120Hz 掉帧；
    // 实时 AGSL 折射渲染保留给底部悬浮液滴导航透镜。
    tintColor = tintColor,
    accentColor = accentColor,
    cornerRadius = cornerRadius,
    bevelWidth = bevelWidth,
    specularBoost = specularBoost,
    dispersionBoost = dispersionBoost
)

/**
 * Jetpack Compose 液态玻璃原生 AGSL 着色器修饰符：
 * - Android 13+ (API 33+)：直接运行 LiquidGlassOpticalEngine.LIQUID_GLASS_AGSL，
 *   在同一 GPU Pass 内完成圆角 SDF 折射边缘、微距色散与 45° 菲涅尔高光渲染，零滚动重组开销。
 * - Android 12 (API 31–32)：自动降级为晶雾顶部高光渐变。
 */
fun Modifier.liquidGlassBackground(
    tintColor: Color,
    accentColor: Color,
    cornerRadius: Dp = 24.dp,
    bevelWidth: Dp = 14.dp,
    specularBoost: Float = 1.2f,
    dispersionBoost: Float = 1.35f
): Modifier = composed {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = remember {
            runCatching { RuntimeShader(LiquidGlassOpticalEngine.LIQUID_GLASS_AGSL) }.getOrNull()
        }
        if (shader != null) {
            Modifier.drawBehind {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                shader.setFloatUniform("uResolution", w, h)
                shader.setFloatUniform("uCornerRadius", cornerRadius.toPx())
                shader.setFloatUniform("uBevelWidth", bevelWidth.toPx())
                shader.setFloatUniform("uSpecularBoost", specularBoost)
                shader.setFloatUniform("uDispersionBoost", dispersionBoost.coerceIn(0f, 2.5f))
                shader.setFloatUniform(
                    "uTintColor",
                    tintColor.red,
                    tintColor.green,
                    tintColor.blue,
                    tintColor.alpha.coerceIn(0f, 1f)
                )
                shader.setFloatUniform(
                    "uAccentColor",
                    accentColor.red,
                    accentColor.green,
                    accentColor.blue,
                    1f
                )
                drawRect(brush = ShaderBrush(shader))
            }
        } else {
            Modifier.drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            tintColor.copy(alpha = 0.92f),
                            tintColor.copy(alpha = 0.78f)
                        )
                    )
                )
            }
        }
    } else {
        Modifier.drawBehind {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        tintColor.copy(alpha = 0.92f),
                        tintColor.copy(alpha = 0.78f)
                    )
                )
            )
        }
    }
}
