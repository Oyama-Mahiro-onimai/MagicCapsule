package com.app.magiccapsule.service.overlay

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import com.app.magiccapsule.model.CapsuleConfig
import com.app.magiccapsule.service.NotificationIconStore

/**
 * 悬浮层表面样式渲染器（单一真源）：
 * 统一服务于 UniversalBannerHost（展开大卡片 / 迷你胶囊 / 小圆点 / 快捷菜单）与
 * CapsuleOverlayAccessibilityService（无障碍顶层横幅），消除重复绘制代码，确保全场景视觉一致。
 */
object OverlaySurfaceStyleRenderer {

    enum class SurfaceKind {
        CARD,
        PILL,
        DOT,
        MENU
    }

    fun dp(ctx: Context, value: Float): Int =
        (value * ctx.resources.displayMetrics.density).toInt()

    fun blendColorOverlay(base: Int, overlay: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val inv = 1f - r
        val a = Color.alpha(base)
        val red = (Color.red(base) * inv + Color.red(overlay) * r).toInt().coerceIn(0, 255)
        val grn = (Color.green(base) * inv + Color.green(overlay) * r).toInt().coerceIn(0, 255)
        val blu = (Color.blue(base) * inv + Color.blue(overlay) * r).toInt().coerceIn(0, 255)
        return Color.argb(a, red, grn, blu)
    }

    fun buildSurfaceDrawable(
        ctx: Context,
        style: String,
        bgInt: Int,
        accentColor: Int,
        kind: SurfaceKind,
        isLandscape: Boolean = false,
        dockSide: Int = 0,
        liquidGlassOpacityPercent: Int = 78,
        liquidGlassBevelDp: Int = 14,
        liquidGlassSpecularPercent: Int = 120,
        liquidGlassDispersionPercent: Int = 135,
        ambientBitmap: Bitmap? = null
    ): Drawable {
        val radiusDp = when (kind) {
            SurfaceKind.CARD -> when (style) {
                CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> if (isLandscape) 14f else 16f
                CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> if (isLandscape) 10f else 12f
                CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> if (isLandscape) 20f else 26f
                else -> if (isLandscape) 20f else 28f
            }
            SurfaceKind.PILL -> when (style) {
                CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> 16f
                CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> 12f
                else -> 22f
            }
            SurfaceKind.MENU -> when (style) {
                CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> 14f
                CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> 11f
                else -> 22f
            }
            SurfaceKind.DOT -> when (style) {
                CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> 11f
                else -> 20f
            }
        }
        val strokeWidthDp = when (style) {
            CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> 0.8f
            CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> if (kind == SurfaceKind.DOT) 1.8f else 1.5f
            CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> 1.2f
            else -> if (kind == SurfaceKind.DOT) 1.5f else 1.1f
        }
        val strokeColor = when (style) {
            CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS -> Color.argb(115, 255, 255, 255)
            CapsuleConfig.VISUAL_STYLE_CLASSIC_CLEAN -> Color.argb(52, 255, 255, 255)
            CapsuleConfig.VISUAL_STYLE_HYPER_NEON -> Color.argb(
                215,
                Color.red(accentColor),
                Color.green(accentColor),
                Color.blue(accentColor)
            )
            else -> Color.argb(
                if (kind == SurfaceKind.DOT) 145 else 100,
                Color.red(accentColor),
                Color.green(accentColor),
                Color.blue(accentColor)
            )
        }
        val rFull = dp(ctx, radiusDp).toFloat()
        if (style == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS) {
            val scaleFactor = when (kind) {
                SurfaceKind.CARD -> 1.1f
                SurfaceKind.PILL -> 0.85f
                SurfaceKind.MENU -> 1.0f
                SurfaceKind.DOT -> 0.72f
            }
            val bevelDp = (liquidGlassBevelDp.coerceIn(4, 28) * scaleFactor).coerceIn(4f, 30f)
            val specBoost = (liquidGlassSpecularPercent.coerceIn(0, 250) / 100f) *
                (if (kind == SurfaceKind.DOT) 1.12f else 1.0f)
            val dispBoost = liquidGlassDispersionPercent.coerceIn(0, 250) / 100f
            val shaderDrawable = LiquidGlassOpticalEngine.createShaderDrawableOrNull(
                tintColor = bgInt,
                accentColor = accentColor,
                cornerRadiusPx = rFull,
                bevelWidthPx = dp(ctx, bevelDp).toFloat(),
                dockSide = if (kind == SurfaceKind.DOT) dockSide else 0,
                specularBoost = specBoost,
                opacityPercent = liquidGlassOpacityPercent,
                dispersionBoost = dispBoost,
                ambientBitmap = ambientBitmap
            )
            if (shaderDrawable != null) return shaderDrawable
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            if (kind == SurfaceKind.DOT) {
                val rZero = 0f
                cornerRadii = when (dockSide) {
                    -1 -> floatArrayOf(rZero, rZero, rFull, rFull, rFull, rFull, rZero, rZero)
                    1 -> floatArrayOf(rFull, rFull, rZero, rZero, rZero, rZero, rFull, rFull)
                    else -> floatArrayOf(rFull, rFull, rFull, rFull, rFull, rFull, rFull, rFull)
                }
            } else {
                cornerRadius = rFull
            }
            if (style == CapsuleConfig.VISUAL_STYLE_LIQUID_GLASS) {
                val glassAlpha = (liquidGlassOpacityPercent.coerceIn(0, 100) * 255 / 100).coerceIn(0, 255)
                val baseGlass = Color.argb(glassAlpha, Color.red(bgInt), Color.green(bgInt), Color.blue(bgInt))
                val topSheen = blendColorOverlay(baseGlass, Color.WHITE, 0.14f)
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
                colors = intArrayOf(topSheen, baseGlass)
            } else {
                setColor(bgInt)
            }
            setStroke(dp(ctx, strokeWidthDp).coerceAtLeast(1), strokeColor)
        }
    }
}

/**
 * 统一的 PendingIntent 后台启动兼容发射器（适配 Android 14+ BAL 与 QQ/微信 VoIP 通话跳转）。
 */
object PendingIntentLauncher {

    fun sendCompat(ctx: Context, pi: PendingIntent?): Boolean {
        if (pi == null) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val sentWithBal = runCatching {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                pi.send(ctx, 0, null, null, null, null, opts.toBundle())
                true
            }.getOrDefault(false)
            if (sentWithBal) return true
        }
        return runCatching {
            pi.send()
            true
        }.getOrDefault(false)
    }

    fun openSourceApp(
        ctx: Context,
        notificationKey: String?,
        contentIntent: PendingIntent?,
        packageName: String,
        isPersistentNonMedia: Boolean = false
    ): Boolean {
        val payload = notificationKey?.let { NotificationIconStore.getPayload(it) }
        val isCall = payload?.isCall == true || isPersistentNonMedia
        val fullScreenPi = payload?.fullScreenIntent
        if (isCall && fullScreenPi != null && fullScreenPi !== contentIntent && fullScreenPi.isActivity) {
            if (sendCompat(ctx, fullScreenPi)) return true
        }
        if (sendCompat(ctx, contentIntent)) return true
        if (fullScreenPi != null && fullScreenPi !== contentIntent && sendCompat(ctx, fullScreenPi)) {
            return true
        }
        if (packageName.isNotBlank()) {
            val liveAppPi = com.app.magiccapsule.service.CapsuleNotificationListener.resolveLiveAppPendingIntent(ctx, packageName)
            if (liveAppPi != null && liveAppPi !== contentIntent && sendCompat(ctx, liveAppPi)) {
                return true
            }
            return runCatching {
                val launch = ctx.packageManager.getLaunchIntentForPackage(packageName)
                if (launch != null) {
                    launch.addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    )
                    ctx.startActivity(launch)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        }
        return false
    }
}
