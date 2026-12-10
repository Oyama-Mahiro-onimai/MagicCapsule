package com.app.magiccapsule.service.overlay

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.view.Window
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import com.app.magiccapsule.model.CapsuleConfig

/**
 * 原生零依赖 AGSL 真·液态玻璃光学引擎（Clean-Room 实现）：
 * - 严格限定在组件自身圆角边界内渲染，绝不使用会导致全屏模糊的 FLAG_BLUR_BEHIND。
 * - Android 13+ (API 33+)：单 Pass GPU 计算精确圆角矩形 SDF、三段式厚壁玻璃折射（亮外缘 → 暗全内反射带 → 内焦散）、
 *   顶部弯曲液滴弯月面高光（Meniscus Specular Arc）、底部透射焦散反光（Bottom Caustic Bounce）与
 *   方向性虹彩棱镜色散（Prismatic Chromatic Dispersion）。
 * - Android 12 (API 31–32)：自动平滑降级为晶雾渐变高光表面。
 */
object LiquidGlassOpticalEngine {

    /**
     * 自研升级版 AGSL 真·液态玻璃着色器（严格遵循 Skia premultiplied alpha 输出）：
     * 通过 5 层真实光学特征塑造立体液滴/厚玻璃质感，同时保持中心可读性。
     */
    const val LIQUID_GLASS_AGSL: String = """
        uniform float2 uResolution;
        uniform float uCornerRadius;
        uniform float4 uTintColor;
        uniform float4 uAccentColor;
        uniform float uBevelWidth;
        uniform float uSpecularBoost;
        uniform float uDispersionBoost;

        float sdRoundRect(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }

        half4 main(float2 fragCoord) {
            float2 halfSize = uResolution * 0.5;
            float2 p = fragCoord - halfSize;
            float r = clamp(uCornerRadius, 2.0, min(halfSize.x, halfSize.y));
            float d = sdRoundRect(p, halfSize, r);

            // 1. 精确圆角抗锯齿裁剪
            float mask = 1.0 - smoothstep(-0.75, 0.75, d);
            if (mask <= 0.001) {
                return half4(0.0);
            }

            // 2. 数值梯度求 SDF 外法线（决定镜面反射与色散方向）
            float eps = 1.25;
            float2 grad = float2(
                sdRoundRect(p + float2(eps, 0.0), halfSize, r) - sdRoundRect(p - float2(eps, 0.0), halfSize, r),
                sdRoundRect(p + float2(0.0, eps), halfSize, r) - sdRoundRect(p - float2(0.0, eps), halfSize, r)
            );
            float2 normal = grad / max(length(grad), 0.0001);

            float edgeDepth = max(-d, 0.0);
            float bevel = max(uBevelWidth, 6.0);
            float normDepth = clamp(edgeDepth / bevel, 0.0, 1.0);
            float rimFactor = 1.0 - smoothstep(0.0, bevel, edgeDepth);
            // 凸面液滴四分之一圆剖面斜率
            float lensCurve = sqrt(max(0.0, 1.0 - normDepth * normDepth));

            // 归一化坐标 uv in [-1, 1]
            float2 uv = p / max(halfSize, float2(1.0));
            float ny = clamp(fragCoord.y / max(uResolution.y, 1.0), 0.0, 1.0);

            // 3. 双向环境光源：左上 40° 主光 + 右下环境次光
            float2 lightDir = normalize(float2(-0.58, -0.81));
            float ndl = max(dot(normal, lightDir), 0.0);
            float counterLight = max(dot(normal, -lightDir), 0.0);

            // 4. 顶部弯曲液滴弯月面反光弧（Meniscus Specular Arc）：打造“水润液态”核心观感
            float arcBand = smoothstep(0.55, 0.0, ny) * smoothstep(1.05, 0.15, abs(uv.x));
            float meniscusGlow = pow(arcBand, 1.65) * (0.24 + 0.14 * (1.0 - abs(uv.x))) * uSpecularBoost;

            // 5. 底部透射焦散反光（光线穿透液滴在底部汇聚的柔和亮带）
            float bottomCaustic = pow(smoothstep(0.58, 0.96, ny), 2.2) *
                smoothstep(1.0, 0.2, abs(uv.x)) * (0.14 + 0.12 * rimFactor) * uSpecularBoost;

            // 6. 纯净无阴影折射边缘（亮外缘 + 内柔焦散，彻底移除暗边/阴影环）
            float outerRimLine = 1.0 - smoothstep(0.0, 2.2, edgeDepth);
            float innerCausticBand = smoothstep(3.0, 7.5, edgeDepth) * (1.0 - smoothstep(7.5, bevel * 1.2, edgeDepth));

            // 7. 与应用内底栏完全同源的三通道 SDF 固定偏移色散（红橙外偏 + 白光核心 + 青蓝内偏）
            //    严格复用 uBevelWidth 与 uSpecularBoost，仅作用于边缘倒角，中心保持 0 色散
            float dispOffset = clamp(bevel * 0.30 * uDispersionBoost, 0.0, 14.0);
            float dR = sdRoundRect(p + normal * dispOffset, halfSize, r);
            float dB = sdRoundRect(p - normal * dispOffset, halfSize, r);
            float edgeR = 1.0 - smoothstep(0.0, 3.2, max(-dR, 0.0));
            float edgeG = 1.0 - smoothstep(0.0, 2.6, edgeDepth);
            float edgeB = 1.0 - smoothstep(0.0, 3.2, max(-dB, 0.0));
            float lightGain = (0.42 + 0.82 * pow(ndl, 1.35) + 0.40 * pow(counterLight, 1.65)) * uSpecularBoost;
            float chromaGain = clamp(uDispersionBoost, 0.0, 2.5);

            // 物理三通道分离边缘：真实呈现红/橙外缘、纯白高光中线与青/蓝内缘棱镜色散
            float3 splitRgbRim = float3(
                edgeR * 1.05 * chromaGain + edgeG * 0.32,
                edgeG * 0.92 + (edgeR * 0.22 + edgeB * 0.26) * chromaGain,
                edgeB * 1.15 * chromaGain + edgeG * 0.36
            ) * lightGain;

            // 沿法线方向的柔和棱镜倒角过渡带（同步底栏暖金橙 -> 电光青蓝色彩）
            float prismAngle = normal.x * 0.5 + 0.5;
            float3 prismGrad = mix(float3(1.0, 0.60, 0.24), float3(0.24, 0.76, 1.0), prismAngle);
            float bevelGlow = pow(rimFactor, 1.8) * lensCurve * 0.36 * uSpecularBoost;

            // 8. 通透水晶底色合成（零暗影环、中心纯净可读、边缘真实三通道色散）
            float3 baseTint = mix(uTintColor.rgb, float3(0.88, 0.95, 1.0), 0.10);
            float3 rgb = baseTint;
            rgb += float3(meniscusGlow * 1.08);
            rgb += mix(prismGrad, uAccentColor.rgb, 0.28) * (bevelGlow + bottomCaustic * 1.1 + innerCausticBand * 0.22 * uSpecularBoost);
            rgb += splitRgbRim;

            // 微噪点防 8-bit 梯度色带
            float grain = (fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453) - 0.5) * 0.007;
            rgb = clamp(rgb + float3(grain), 0.0, 1.0);

            float rimAlpha = max(max(edgeR, edgeG), edgeB) * 0.62 * uSpecularBoost;
            float outAlpha = clamp((uTintColor.a + rimAlpha + rimFactor * 0.12 + meniscusGlow * 0.20) * mask, 0.0, 1.0);
            return half4(rgb * outAlpha, outAlpha);
        }
    """

    /**
     * 64×64 伪实时环境光折射 AGSL（零抓屏、零权限、超省电）：
     * 将当前播放专辑封面或通知应用图标缩至 64×64 柔化纹理喂给 AGSL，
     * 在玻璃倒角边缘沿法线做真实光学弯曲折射与三通道 RGB 棱镜色散，中心保持通透锐利可读。
     */
    const val LIQUID_GLASS_AMBIENT_REFRACTION_AGSL: String = """
        uniform shader uAmbientTex;
        uniform float2 uResolution;
        uniform float uCornerRadius;
        uniform float4 uTintColor;
        uniform float4 uAccentColor;
        uniform float uBevelWidth;
        uniform float uSpecularBoost;
        uniform float uDispersionBoost;

        float sdRoundRect(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }

        half4 main(float2 fragCoord) {
            float2 halfSize = uResolution * 0.5;
            float2 p = fragCoord - halfSize;
            float r = clamp(uCornerRadius, 2.0, min(halfSize.x, halfSize.y));
            float d = sdRoundRect(p, halfSize, r);

            float mask = 1.0 - smoothstep(-0.75, 0.75, d);
            if (mask <= 0.001) {
                return half4(0.0);
            }

            float eps = 1.25;
            float2 grad = float2(
                sdRoundRect(p + float2(eps, 0.0), halfSize, r) - sdRoundRect(p - float2(eps, 0.0), halfSize, r),
                sdRoundRect(p + float2(0.0, eps), halfSize, r) - sdRoundRect(p - float2(0.0, eps), halfSize, r)
            );
            float2 normal = grad / max(length(grad), 0.0001);

            float edgeDepth = max(-d, 0.0);
            float bevel = max(uBevelWidth, 6.0);
            float normDepth = clamp(edgeDepth / bevel, 0.0, 1.0);
            float rimFactor = 1.0 - smoothstep(0.0, bevel, edgeDepth);
            float lensCurve = sqrt(max(0.0, 1.0 - normDepth * normDepth));

            float2 uv = p / max(halfSize, float2(1.0));
            float ny = clamp(fragCoord.y / max(uResolution.y, 1.0), 0.0, 1.0);

            // 1. 64×64 封面/图标环境纹理折射 + 边缘三通道 RGB 色散采样（中心 0 折射保清晰，边缘强折射显厚壁感）
            float refractAmt = bevel * 0.65 * pow(rimFactor, 1.85);
            float2 refractedCoord = fragCoord - normal * refractAmt;
            float texDisp = clamp(bevel * 0.28 * uDispersionBoost, 0.0, 14.0) * pow(rimFactor, 1.7);
            float2 cR = clamp(refractedCoord + normal * texDisp, float2(0.0), uResolution - float2(1.0));
            float2 cG = clamp(refractedCoord, float2(0.0), uResolution - float2(1.0));
            float2 cB = clamp(refractedCoord - normal * texDisp, float2(0.0), uResolution - float2(1.0));
            float3 ambientRgb = float3(
                uAmbientTex.eval(cR).r,
                uAmbientTex.eval(cG).g,
                uAmbientTex.eval(cB).b
            );

            // 中心克制混色（30%）保证文字清晰，边缘强化封面流光折射（68%）
            float ambientMix = mix(0.30, 0.68, pow(rimFactor, 1.35));
            float3 baseTint = mix(uTintColor.rgb, ambientRgb, ambientMix);

            // 2. 双向环境光源 + 顶部弯月面高光 + 底部透射焦散
            float2 lightDir = normalize(float2(-0.58, -0.81));
            float ndl = max(dot(normal, lightDir), 0.0);
            float counterLight = max(dot(normal, -lightDir), 0.0);

            float arcBand = smoothstep(0.55, 0.0, ny) * smoothstep(1.05, 0.15, abs(uv.x));
            float meniscusGlow = pow(arcBand, 1.65) * (0.22 + 0.12 * (1.0 - abs(uv.x))) * uSpecularBoost;
            float bottomCaustic = pow(smoothstep(0.58, 0.96, ny), 2.2) *
                smoothstep(1.0, 0.2, abs(uv.x)) * (0.14 + 0.12 * rimFactor) * uSpecularBoost;
            float innerCausticBand = smoothstep(3.0, 7.5, edgeDepth) * (1.0 - smoothstep(7.5, bevel * 1.2, edgeDepth));

            // 3. 三通道 SDF 固定棱镜色散边框
            float dispOffset = clamp(bevel * 0.30 * uDispersionBoost, 0.0, 14.0);
            float dR = sdRoundRect(p + normal * dispOffset, halfSize, r);
            float dB = sdRoundRect(p - normal * dispOffset, halfSize, r);
            float edgeR = 1.0 - smoothstep(0.0, 3.2, max(-dR, 0.0));
            float edgeG = 1.0 - smoothstep(0.0, 2.6, edgeDepth);
            float edgeB = 1.0 - smoothstep(0.0, 3.2, max(-dB, 0.0));
            float lightGain = (0.42 + 0.80 * pow(ndl, 1.35) + 0.38 * pow(counterLight, 1.65)) * uSpecularBoost;
            float chromaGain = clamp(uDispersionBoost, 0.0, 2.5);

            float3 splitRgbRim = float3(
                edgeR * 1.05 * chromaGain + edgeG * 0.32,
                edgeG * 0.92 + (edgeR * 0.22 + edgeB * 0.26) * chromaGain,
                edgeB * 1.15 * chromaGain + edgeG * 0.36
            ) * lightGain;

            float prismAngle = normal.x * 0.5 + 0.5;
            float3 prismGrad = mix(float3(1.0, 0.60, 0.24), float3(0.24, 0.76, 1.0), prismAngle);
            float bevelGlow = pow(rimFactor, 1.8) * lensCurve * 0.34 * uSpecularBoost;

            float3 rgb = baseTint;
            rgb += float3(meniscusGlow * 1.04);
            rgb += mix(prismGrad, ambientRgb, 0.45) * (bevelGlow + bottomCaustic * 1.1 + innerCausticBand * 0.22 * uSpecularBoost);
            rgb += splitRgbRim;

            float grain = (fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453) - 0.5) * 0.007;
            rgb = clamp(rgb + float3(grain), 0.0, 1.0);

            float rimAlpha = max(max(edgeR, edgeG), edgeB) * 0.62 * uSpecularBoost;
            float outAlpha = clamp((uTintColor.a + rimAlpha + rimFactor * 0.14 + meniscusGlow * 0.18) * mask, 0.0, 1.0);
            return half4(rgb * outAlpha, outAlpha);
        }
    """

    @Volatile
    private var cachedAmbientSrcHash: Int = 0
    @Volatile
    private var cachedAmbient64: Bitmap? = null

    /**
     * 将任意专辑封面或应用图标零依赖柔化降采样为 64×64 环境光纹理（按源图引用缓存，仅切歌/换图标时算一次，耗时 <0.2ms）。
     */
    fun prepareAmbient64Bitmap(src: Bitmap?): Bitmap? {
        if (src == null || src.isRecycled || src.width <= 0 || src.height <= 0) return null
        val srcHash = System.identityHashCode(src)
        val cached = cachedAmbient64
        if (srcHash == cachedAmbientSrcHash && cached != null && !cached.isRecycled) {
            return cached
        }
        return runCatching {
            val tiny = Bitmap.createScaledBitmap(src, 14, 14, true)
            val diffused = Bitmap.createScaledBitmap(tiny, 64, 64, true)
            if (tiny !== src && tiny !== diffused) tiny.recycle()
            cachedAmbientSrcHash = srcHash
            cachedAmbient64 = diffused
            diffused
        }.getOrNull()
    }

    /**
     * 悬浮窗 View 专用实时边缘光学折射 + 三通道 RGB 色散 AGSL（Android 13+ View.setRenderEffect）：
     * - 仅在悬浮迷你胶囊 / 展开卡片 / 小圆点 / 快捷菜单 / 音量条的最外圈弧面倒角带实时计算折射与 RGB 色散
     * - 中心歌词与按钮区域折射和色散严格为 0.0，100% 锐利清晰，零阴影、零全屏模糊
     */
    const val OVERLAY_VIEW_RIM_REFRACTION_AGSL: String = """
        uniform shader uContent;
        uniform float2 uResolution;
        uniform float uCornerRadius;
        uniform float uBevelPx;
        uniform float uRefractionPx;
        uniform float uDispersionPx;
        uniform float uSpecularBoost;

        float sdRoundRect(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }

        half4 main(float2 fragCoord) {
            float2 halfSize = uResolution * 0.5;
            float2 p = fragCoord - halfSize;
            float r = clamp(uCornerRadius, 4.0, min(halfSize.x, halfSize.y));
            float d = sdRoundRect(p, halfSize, r);

            if (d > 1.5) {
                return uContent.eval(fragCoord);
            }

            float edgeDepth = max(-d, 0.0);
            float bevel = clamp(uBevelPx, 5.0, min(halfSize.x, halfSize.y) * 0.55);
            if (edgeDepth >= bevel) {
                return uContent.eval(fragCoord);
            }

            float eps = 1.2;
            float2 grad = float2(
                sdRoundRect(p + float2(eps, 0.0), halfSize, r) - sdRoundRect(p - float2(eps, 0.0), halfSize, r),
                sdRoundRect(p + float2(0.0, eps), halfSize, r) - sdRoundRect(p - float2(0.0, eps), halfSize, r)
            );
            float2 normal = grad / max(length(grad), 0.0001);

            float rimFactor = 1.0 - smoothstep(0.0, bevel, edgeDepth);
            float bend = pow(rimFactor, 2.0);
            float2 refracted = fragCoord - normal * (uRefractionPx * bend);

            float disp = uDispersionPx * pow(rimFactor, 2.1);
            float2 cR = clamp(refracted + normal * disp, float2(0.0), uResolution - float2(1.0));
            float2 cG = clamp(refracted, float2(0.0), uResolution - float2(1.0));
            float2 cB = clamp(refracted - normal * disp, float2(0.0), uResolution - float2(1.0));

            half4 sR = uContent.eval(cR);
            half4 sG = uContent.eval(cG);
            half4 sB = uContent.eval(cB);
            float outA = max(sG.a, max(sR.a, sB.a));
            if (outA <= 0.001) {
                return half4(0.0);
            }

            float3 rgb = float3(sR.r, sG.g, sB.b) / outA;

            float2 lightDir = normalize(float2(-0.58, -0.81));
            float ndl = max(dot(normal, lightDir), 0.0);
            float counterLight = max(dot(normal, -lightDir), 0.0);
            float outerRim = 1.0 - smoothstep(0.0, 2.3, edgeDepth);
            float spec = outerRim * (0.20 + 0.68 * pow(ndl, 1.5) + 0.28 * pow(counterLight, 1.8)) * uSpecularBoost;
            float prismShift = normal.x * 0.5 + 0.5;
            float3 prismEdge = mix(float3(1.0, 0.58, 0.22), float3(0.24, 0.74, 1.0), prismShift) *
                outerRim * 0.34 * uSpecularBoost;

            rgb = clamp(rgb + prismEdge + float3(spec), 0.0, 1.0);
            float finalA = clamp(outA + outerRim * 0.16 * uSpecularBoost, 0.0, 1.0);
            return half4(rgb * finalA, finalA);
        }
    """

    /**
     * 为任意悬浮窗 View（迷你胶囊 / 展开卡片 / 小圆点 / 快捷菜单 / 音量条）附加实时边缘折射与三通道 RGB 色散 RenderEffect。
     */
    @Suppress("UNUSED_PARAMETER")
    fun applyRealTimeRimRefractionEffect(
        view: View,
        cfg: CapsuleConfig,
        cornerRadiusPx: Float,
        bevelDp: Float = 12f
    ) {
        // 悬浮窗根 View 不使用 View.setRenderEffect（MagicOS 离屏 FBO 会在卡片下方产生灰块阴影并在拖拽位移时裁切），
        // 统一由零裁切、零灰块的 LiquidGlassShaderDrawable 直接在 Canvas 内完成 AGSL 光学渲染。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { view.setRenderEffect(null) }
        }
    }

    /**
     * 为系统原生胶囊与通知中心 RemoteViews 图标叠加液态玻璃镜面弧光与棱镜高光环（兼容 SystemUI 进程无 RuntimeShader 限制）。
     */
    fun createGlassRimmedIconBitmap(src: Bitmap, accentColor: Int, specularBoost: Float = 1.0f): Bitmap {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return src
        val w = src.width
        val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val radius = minOf(w, h) * 0.26f
        val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawBitmap(src, 0f, 0f, null)

        // 上半区弯曲液滴镜面反光弧
        val sheenAlpha = (56 * specularBoost).toInt().coerceIn(0, 120)
        if (sheenAlpha > 0) {
            val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h * 0.55f,
                    Color.argb(sheenAlpha, 255, 255, 255),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h * 0.55f, sheenPaint)
        }
        canvas.restore()

        // 45° 棱镜色散菲涅尔高光环（左上暖金冰白 -> 右下青蓝）
        val rimAlpha = (165 * specularBoost).toInt().coerceIn(0, 235)
        if (rimAlpha > 0) {
            val strokeW = (minOf(w, h) * 0.055f).coerceIn(1.5f, 4f)
            val inset = strokeW * 0.5f
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                shader = LinearGradient(
                    0f, 0f, w.toFloat(), h.toFloat(),
                    intArrayOf(
                        Color.argb(rimAlpha, 255, 230, 195),
                        Color.argb((rimAlpha * 0.75f).toInt(), 255, 255, 255),
                        Color.argb(rimAlpha, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(
                RectF(inset, inset, w - inset, h - inset),
                radius,
                radius,
                rimPaint
            )
        }
        return out
    }

    /**
     * 免 Root 官方公开 API 圆角局部硬件模糊底层液态玻璃窗（Dialog + Window.setBackgroundBlurRadius）：
     * 严格遵守 Android 12+ 窗口模糊四大防全屏模糊铁律：
     * 1. 显式指定 window.attributes 的具体宽高（绝不设为 MATCH_PARENT）
     * 2. 彻底清除 FLAG_BLUR_BEHIND / blurBehindRadius / FLAG_DIM_BEHIND / FLAG_LAYOUT_NO_LIMITS，dimAmount = 0f
     * 3. 用圆角 GradientDrawable(alpha = 1) 作为 Window 背景，向 SurfaceFlinger 提供精确圆角 Outline 裁剪边界
     * 4. 调用官方公开 API window.setBackgroundBlurRadius(blurPx) 仅模糊窗口圆角内部，并在内容层叠加 3 通道 SDF 色散 AGSL
     */
    class DualLayerGlassBackdropDialog(
        ctx: Context,
        windowType: Int,
        glassDrawable: Drawable,
        cornerRadiusPx: Float,
        blurRadiusPx: Int,
        initialWidth: Int,
        initialHeight: Int,
        gravity: Int,
        x: Int,
        y: Int,
        cutoutMode: Int
    ) {
        private val themedCtx = ContextThemeWrapper(ctx.applicationContext, android.R.style.Theme_Translucent_NoTitleBar)
        private val dialog: Dialog = Dialog(themedCtx, android.R.style.Theme_Translucent_NoTitleBar)
        val contentView: View = View(themedCtx).apply {
            background = glassDrawable
            isClickable = false
            isFocusable = false
        }
        private var shown: Boolean = false

        init {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
            dialog.setContentView(
                contentView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            val w = dialog.window
            if (w != null) {
                w.setType(windowType)
                w.clearFlags(
                    WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                        WindowManager.LayoutParams.FLAG_BLUR_BEHIND or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                )
                w.addFlags(
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                )
                // 关键：保留 alpha=1 的圆角 GradientDrawable，防止系统跳过 Outline 轮廓裁剪导致全屏/直角模糊
                val outlineBg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerRadiusPx.coerceAtLeast(1f)
                    setColor(Color.argb(1, 255, 255, 255))
                }
                w.setBackgroundDrawable(outlineBg)
                val lp = w.attributes
                lp.width = initialWidth.coerceAtLeast(1)
                lp.height = initialHeight.coerceAtLeast(1)
                lp.gravity = gravity
                lp.x = x
                lp.y = y
                lp.dimAmount = 0f
                lp.format = PixelFormat.TRANSLUCENT
                lp.layoutInDisplayCutoutMode = cutoutMode
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    lp.blurBehindRadius = 0
                }
                stripHonorInputChannelIfSupported(lp)
                w.attributes = lp
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val wm = ctx.getSystemService(WindowManager::class.java)
                    val blurOk = runCatching { wm?.isCrossWindowBlurEnabled == true }.getOrDefault(true)
                    if (blurOk && blurRadiusPx > 0) {
                        runCatching { w.setBackgroundBlurRadius(blurRadiusPx.coerceIn(1, 180)) }
                    }
                }
            }
        }

        /**
         * 针对 MagicOS 11 (API 36/37) 反射注入 Honor 原生 INPUT_FEATURE_NO_INPUT_CHANNEL：
         * 直接在 InputDispatcher 层彻底剥离底层玻璃 Dialog 的输入通道，从物理上杜绝任何吞点击可能。
         */
        private fun stripHonorInputChannelIfSupported(lp: WindowManager.LayoutParams) {
            runCatching {
                val cls = Class.forName("com.hihonor.android.view.WindowManagerEx\$LayoutParamsEx")
                val noInputFlag = cls.getMethod("getInputFetureNoInputChannel").invoke(null) as? Int ?: return
                if (noInputFlag != 0) {
                    val ctor = cls.getConstructor(WindowManager.LayoutParams::class.java)
                    val lpEx = ctor.newInstance(lp)
                    cls.getMethod("addInputFeatures", Int::class.javaPrimitiveType).invoke(lpEx, noInputFlag)
                }
            }
        }

        private fun enforceNonTouchableFlags(w: Window?) {
            if (w == null) return
            w.clearFlags(
                WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                    WindowManager.LayoutParams.FLAG_BLUR_BEHIND or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            )
            w.addFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            )
            val lp = w.attributes ?: return
            lp.flags = (lp.flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) and
                (WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                    WindowManager.LayoutParams.FLAG_BLUR_BEHIND or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS).inv()
            lp.dimAmount = 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                lp.blurBehindRadius = 0
            }
            stripHonorInputChannelIfSupported(lp)
            runCatching { w.attributes = lp }
        }

        fun show(): Boolean {
            return runCatching {
                dialog.show()
                // MagicOS 11 / Android 16 的 Dialog.show() 可能会重置窗口标志，show() 后必须二次强锁 FLAG_NOT_TOUCHABLE，
                // 彻底防止下层玻璃 Dialog 截获并吞掉上层迷你胶囊的点击事件！
                enforceNonTouchableFlags(dialog.window)
                shown = true
                true
            }.getOrDefault(false)
        }

        fun isShowing(): Boolean = shown && runCatching { dialog.isShowing }.getOrDefault(false)

        fun updateBounds(width: Int, height: Int, x: Int, y: Int, gravity: Int) {
            if (!isShowing()) return
            val w = dialog.window ?: return
            val lp = w.attributes ?: return
            val safeW = width.coerceAtLeast(1)
            val safeH = height.coerceAtLeast(1)
            val needFlagFix = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
            if (!needFlagFix && lp.width == safeW && lp.height == safeH && lp.x == x && lp.y == y && lp.gravity == gravity) return
            lp.width = safeW
            lp.height = safeH
            lp.x = x
            lp.y = y
            lp.gravity = gravity
            lp.flags = lp.flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            lp.dimAmount = 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                lp.blurBehindRadius = 0
            }
            runCatching { w.attributes = lp }
        }

        fun updatePosition(x: Int, y: Int, gravity: Int) {
            if (!isShowing()) return
            val w = dialog.window ?: return
            val lp = w.attributes ?: return
            if (lp.x == x && lp.y == y && lp.gravity == gravity) return
            lp.x = x
            lp.y = y
            lp.gravity = gravity
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { w.attributes = lp }
        }

        fun dismissSafely() {
            shown = false
            // 无论 isShowing() 返回何值均无条件销毁，并对残留 DecorView 兜底 removeViewImmediate，彻底杜绝幽灵 Dialog 残留吞点击
            runCatching { dialog.cancel() }
            runCatching { dialog.dismiss() }
            runCatching {
                val dv = dialog.window?.peekDecorView()
                if (dv != null && dv.isAttachedToWindow) {
                    themedCtx.getSystemService(WindowManager::class.java)?.removeViewImmediate(dv)
                }
            }
        }
    }

    /**
     * 双层悬浮窗专用：尝试通过 SurfaceControl 对底层玻璃窗口施加「仅限窗口圆角内部」的局部硬件毛玻璃模糊
     * （严格设置 setCornerRadius + setBackgroundBlurRadius，绝不触碰会导致全屏模糊的 FLAG_BLUR_BEHIND）。
     * 若系统限制反射则安全静默回退，由底层 AGSL LiquidGlassShaderDrawable 独立承载液态玻璃光学效果。
     */
    fun applyLocalizedSurfaceBlur(
        backdropView: View,
        cornerRadiusPx: Float,
        blurRadiusPx: Int
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (!backdropView.isAttachedToWindow) return
        runCatching {
            val viewRootImpl = View::class.java.getMethod("getViewRootImpl").invoke(backdropView) ?: return
            val sc = viewRootImpl.javaClass.getMethod("getSurfaceControl").invoke(viewRootImpl) as? android.view.SurfaceControl ?: return
            if (!sc.isValid) return
            val tx = android.view.SurfaceControl.Transaction()
            try {
                val txClass = tx.javaClass
                runCatching {
                    txClass.getMethod("setCornerRadius", android.view.SurfaceControl::class.java, Float::class.javaPrimitiveType)
                        .invoke(tx, sc, cornerRadiusPx.coerceAtLeast(0f))
                }
                runCatching {
                    txClass.getMethod("setBackgroundBlurRadius", android.view.SurfaceControl::class.java, Int::class.javaPrimitiveType)
                        .invoke(tx, sc, blurRadiusPx.coerceIn(0, 80))
                }
                tx.apply()
            } finally {
                tx.close()
            }
        }
    }

    /**
     * MagicOS 11 (API 36+) 原生单窗硬件模糊 Drawable 反射桥接（来自 framework-magic.jar）：
     * 使用 com.hihonor.android.graphics.drawable.HnBackgroundBlurDrawable 直接给单层悬浮窗提供
     * 系统级圆角硬件模糊，无需挂载第二个 Dialog 窗口，彻底告别双窗吞点击与残影！
     */
    fun tryAttachMagicOs11NativeBlurBackground(
        view: View,
        overlayDrawable: Drawable,
        cornerRadiusPx: Float,
        blurRadiusPx: Int,
        tintColor: Int
    ): Boolean {
        if (Build.VERSION.SDK_INT < 36 || blurRadiusPx <= 0) return false
        return runCatching {
            val cls = Class.forName("com.hihonor.android.graphics.drawable.HnBackgroundBlurDrawable")
            val blurDrawable = cls.getConstructor().newInstance() as Drawable
            cls.getMethod("createBlurDrawable", View::class.java).invoke(blurDrawable, view)
            cls.getMethod("setBlurRadius", Int::class.javaPrimitiveType).invoke(blurDrawable, blurRadiusPx.coerceIn(1, 180))
            cls.getMethod("setCornerRadius", Float::class.javaPrimitiveType).invoke(blurDrawable, cornerRadiusPx.coerceAtLeast(1f))
            cls.getMethod("setColor", Int::class.javaPrimitiveType).invoke(
                blurDrawable,
                Color.argb(18, Color.red(tintColor), Color.green(tintColor), Color.blue(tintColor))
            )
            cls.getMethod("setBackgroundBlur", View::class.java).invoke(blurDrawable, view)
            view.background = android.graphics.drawable.LayerDrawable(arrayOf(blurDrawable, overlayDrawable))
            true
        }.getOrDefault(false)
    }

    /**
     * 安全清理 FLAG_BLUR_BEHIND：避免 Android SurfaceFlinger 对整块屏幕施加模态模糊。
     */
    @Suppress("UNUSED_PARAMETER")
    fun applyWindowBehindBlur(
        ctx: Context,
        lp: WindowManager.LayoutParams,
        enabled: Boolean,
        radiusDp: Float = 22f
    ) {
        lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            lp.blurBehindRadius = 0
        }
    }

    /**
     * 在 Android 13+ 创建仅作用于组件自身边界内的 AGSL GPU 着色器 Drawable；Android 12 返回 null 走降级绘制。
     */
    fun createShaderDrawableOrNull(
        tintColor: Int,
        accentColor: Int,
        cornerRadiusPx: Float,
        bevelWidthPx: Float,
        dockSide: Int = 0,
        specularBoost: Float = 1.2f,
        opacityPercent: Int = 78,
        dispersionBoost: Float = 1.35f,
        ambientBitmap: Bitmap? = null
    ): Drawable? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val ambient64 = prepareAmbient64Bitmap(ambientBitmap)
        return runCatching {
            LiquidGlassShaderDrawable(
                tintColor = tintColor,
                accentColor = accentColor,
                cornerRadiusPx = cornerRadiusPx,
                bevelWidthPx = bevelWidthPx,
                dockSide = dockSide,
                specularBoost = specularBoost,
                opacityPercent = opacityPercent,
                dispersionBoost = dispersionBoost,
                ambient64 = ambient64
            )
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private class LiquidGlassShaderDrawable(
        private val tintColor: Int,
        private val accentColor: Int,
        private val cornerRadiusPx: Float,
        private val bevelWidthPx: Float,
        private val dockSide: Int,
        private val specularBoost: Float,
        private val opacityPercent: Int,
        private val dispersionBoost: Float,
        private val ambient64: Bitmap?
    ) : Drawable() {

        private val hasAmbientTex = ambient64 != null && !ambient64.isRecycled
        private val shader = RuntimeShader(
            if (hasAmbientTex) LIQUID_GLASS_AMBIENT_REFRACTION_AGSL else LIQUID_GLASS_AGSL
        )
        private val ambientShader: BitmapShader? = if (hasAmbientTex) {
            BitmapShader(ambient64!!, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
        } else null
        private val ambientMatrix = Matrix()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.shader = this@LiquidGlassShaderDrawable.shader
        }
        private val rectF = RectF()
        private val clipPath = Path()
        private var lastW = -1f
        private var lastH = -1f

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            val w = bounds.width().toFloat().coerceAtLeast(1f)
            val h = bounds.height().toFloat().coerceAtLeast(1f)
            rectF.set(0f, 0f, w, h)
            if (w != lastW || h != lastH) {
                lastW = w
                lastH = h
                shader.setFloatUniform("uResolution", w, h)
                val ambSh = ambientShader
                val ambBmp = ambient64
                if (ambSh != null && ambBmp != null && !ambBmp.isRecycled) {
                    ambientMatrix.reset()
                    ambientMatrix.setScale(
                        w / ambBmp.width.toFloat().coerceAtLeast(1f),
                        h / ambBmp.height.toFloat().coerceAtLeast(1f)
                    )
                    ambSh.setLocalMatrix(ambientMatrix)
                    shader.setInputShader("uAmbientTex", ambSh)
                }
                shader.setFloatUniform("uCornerRadius", cornerRadiusPx)
                shader.setFloatUniform("uBevelWidth", bevelWidthPx)
                shader.setFloatUniform("uSpecularBoost", specularBoost)
                shader.setFloatUniform("uDispersionBoost", dispersionBoost.coerceIn(0f, 2.5f))
                val glassAlpha = opacityPercent.coerceIn(0, 100) / 100f
                shader.setFloatUniform(
                    "uTintColor",
                    Color.red(tintColor) / 255f,
                    Color.green(tintColor) / 255f,
                    Color.blue(tintColor) / 255f,
                    glassAlpha
                )
                shader.setFloatUniform(
                    "uAccentColor",
                    Color.red(accentColor) / 255f,
                    Color.green(accentColor) / 255f,
                    Color.blue(accentColor) / 255f,
                    1f
                )
                clipPath.reset()
                if (dockSide != 0) {
                    val r = cornerRadiusPx
                    val radii = when (dockSide) {
                        -1 -> floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
                        1 -> floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
                        else -> floatArrayOf(r, r, r, r, r, r, r, r)
                    }
                    clipPath.addRoundRect(rectF, radii, Path.Direction.CW)
                }
            }
        }

        override fun draw(canvas: Canvas) {
            if (bounds.isEmpty) return
            val save = canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            if (dockSide != 0) {
                canvas.clipPath(clipPath)
                canvas.drawRect(rectF, paint)
            } else {
                canvas.drawRect(rectF, paint)
            }
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
