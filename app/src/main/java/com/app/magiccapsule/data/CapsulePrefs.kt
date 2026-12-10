package com.app.magiccapsule.data

import android.app.NotificationManager
import android.content.Context
import com.app.magiccapsule.model.CapsuleConfig

class CapsulePrefs(context: Context) {

    companion object {
        @Volatile
        private var memoryCache: CapsuleConfig? = null
    }

    private val sp = context.applicationContext
        .getSharedPreferences("magic_capsule_prefs", Context.MODE_PRIVATE)

    fun load(): CapsuleConfig {
        memoryCache?.let { return it }
        val rawWhitelist = sp.getStringSet("auto_whitelist_packages", emptySet())
        val whitelistCopy = rawWhitelist?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
        val loaded = CapsuleConfig(
            businessName = sp.getString("business_name", "通知") ?: "通知",
            mainText = sp.getString("main_text", "等待新通知") ?: "等待新通知",
            subText = sp.getString("sub_text", "点击卡片返回应用") ?: "点击卡片返回应用",
            template = sp.getString("template", CapsuleConfig.TEMPLATE_IMAGE_TEXT)
                ?: CapsuleConfig.TEMPLATE_IMAGE_TEXT,
            brandColor = sp.getInt("brand_color", 1).coerceIn(1, 12),
            enableTimer = sp.getBoolean("enable_timer", false),
            timerMinutes = sp.getInt("timer_minutes", 5).coerceAtLeast(1),
            refreshIntervalSec = sp.getInt("refresh_interval_sec", 30).coerceIn(10, 300),
            enableCapsuleEngine = sp.getBoolean("enable_capsule_engine", true),
            autoMirrorNotifications = sp.getBoolean("auto_mirror_notifications", true),
            ignoreOngoingInAutoMode = sp.getBoolean("ignore_ongoing_in_auto", true),
            autoThrottleIntervalSec = sp.getInt("auto_throttle_interval_sec", 5).coerceIn(1, 60),
            whitelistOnlyInAutoMode = sp.getBoolean("whitelist_only_in_auto", false),
            autoWhitelistPackages = whitelistCopy,
            capsuleAutoDismiss = sp.getBoolean("capsule_auto_dismiss", true),
            capsuleHoldDurationSec = sp.getInt("capsule_hold_duration_sec", 8).coerceIn(2, 60),
            manualIconPreset = sp.getString("manual_icon_preset", CapsuleConfig.ICON_APP)
                ?: CapsuleConfig.ICON_APP,
            capsuleFollowBannerStyle = sp.getBoolean("capsule_follow_banner_style", true),
            capsuleAcquireMode = sp.getString("capsule_acquire_mode", CapsuleConfig.ACQUIRE_UNIFIED_BANNER)
                ?: CapsuleConfig.ACQUIRE_UNIFIED_BANNER,
            capsuleDeliveryMode = sp.getString("capsule_delivery_mode", CapsuleConfig.DELIVERY_DIRECT_NOTIFY)
                ?: CapsuleConfig.DELIVERY_DIRECT_NOTIFY,
            minChannelImportance = sp.getInt("min_channel_importance", NotificationManager.IMPORTANCE_DEFAULT)
                .coerceIn(NotificationManager.IMPORTANCE_LOW, NotificationManager.IMPORTANCE_HIGH),
            autoLaunchCallFullScreen = sp.getBoolean("auto_launch_call_fullscreen", true),
            capsuleQuietChannelWhenBannerOn = sp.getBoolean("capsule_quiet_channel_when_banner_on", true),
            enableOverlayBanner = sp.getBoolean("enable_overlay_banner", false),
            bannerIgnoreOngoing = sp.getBoolean("banner_ignore_ongoing", true),
            suppressSystemHeadsUp = sp.getBoolean("suppress_system_heads_up", false),
            overlayBannerDurationSec = sp.getInt("overlay_banner_duration_sec", 6).coerceIn(2, 30),
            pinImportantBannerToPill = sp.getBoolean("pin_important_banner_to_pill", true),
            autoSwitchDualMediaByForeground = sp.getBoolean("auto_switch_dual_media_fg", true),
            customLrcSourceEnabled = sp.getBoolean("custom_lrc_source_enabled", false),
            selectedLrcSources = (sp.getStringSet("selected_lrc_sources", null)?.toSet()
                ?.takeIf { it.isNotEmpty() }
                ?: setOf("KuGou", "NetEase", "QQMusic", "LrcApi", "LRCLIB")),
            overlayBannerOffsetXPx = sp.getInt("overlay_banner_offset_x_px", 0).coerceIn(-240, 240),
            overlayBannerOffsetYPx = sp.getInt("overlay_banner_offset_y_px", 0).coerceIn(-120, 360),
            overlayBannerPaddingVPx = sp.getInt("overlay_banner_padding_v_px", 36).coerceIn(8, 120),
            landscapeBannerWidthPercent = sp.getInt("landscape_banner_width_percent", 46).coerceIn(32, 75),
            landscapeBannerOffsetXPx = sp.getInt("landscape_banner_offset_x_px", 0).coerceIn(-400, 400),
            landscapeBannerOffsetYPx = sp.getInt("landscape_banner_offset_y_px", 32).coerceIn(0, 240),
            landscapeBannerPaddingVPx = sp.getInt("landscape_banner_padding_v_px", 14).coerceIn(6, 60),
            portraitCapsuleOffsetXPx = sp.getInt("portrait_capsule_offset_x_px", 0).coerceIn(-120, 120),
            portraitCapsuleOffsetYPx = sp.getInt("portrait_capsule_offset_y_px", 0).coerceIn(-60, 140),
            landscapeCapsuleOffsetXPx = sp.getInt("landscape_capsule_offset_x_px", 0).coerceIn(-160, 160),
            landscapeCapsuleOffsetYPx = sp.getInt("landscape_capsule_offset_y_px", 0).coerceIn(-40, 120),
            overlayBannerBgHex = sp.getString("overlay_banner_bg_hex", "#FF101816") ?: "#FF101816",
            overlayBannerTitleColorHex = sp.getString("overlay_banner_title_hex", "#FFFFFFFF") ?: "#FFFFFFFF",
            overlayBannerDetailColorHex = sp.getString("overlay_banner_detail_hex", "#FFB8D8CC") ?: "#FFB8D8CC",
            overlayBannerAlphaPercent = sp.getInt("overlay_banner_alpha_percent", 92).coerceIn(20, 100),
            cardLayoutStyle = sp.getString("card_layout_style", CapsuleConfig.LAYOUT_COMPACT_ROW)
                ?: CapsuleConfig.LAYOUT_COMPACT_ROW,
            cardBgHex = sp.getString("card_bg_hex", "#FF0D1F18") ?: "#FF0D1F18",
            cardBgAlphaPercent = sp.getInt("card_bg_alpha_percent", 100).coerceIn(0, 100),
            cardBgGrayscalePercent = sp.getInt("card_bg_grayscale_percent", 0).coerceIn(0, 100),
            compactBgFollowSystemGlass = sp.getBoolean("compact_bg_follow_system_glass", false),
            titleColorHex = sp.getString("title_color_hex", "#FFECFDF5") ?: "#FFECFDF5",
            detailColorHex = sp.getString("detail_color_hex", "#FF6EE7B7") ?: "#FF6EE7B7",
            btnBgHex = sp.getString("btn_bg_hex", "#FF065F46") ?: "#FF065F46",
            accentColorHex = sp.getString("accent_color_hex", "#FF34D399") ?: "#FF34D399",
            titleSizeSp = sp.getFloat("title_size_sp", 15f).coerceIn(10f, 26f),
            detailSizeSp = sp.getFloat("detail_size_sp", 12f).coerceIn(8f, 20f),
            btnSizeSp = sp.getFloat("btn_size_sp", 12f).coerceIn(9f, 16f),
            bannerLyricTextSizePx = sp.getFloat("banner_lyric_text_size_px", 36f).coerceIn(20f, 72f),
            capsuleLyricTextSizePx = sp.getFloat("capsule_lyric_text_size_px", 30f).coerceIn(16f, 56f),
            showAccentBar = sp.getBoolean("show_accent_bar", false),
            showTimestamp = sp.getBoolean("show_timestamp", false),
            showActions = sp.getBoolean("show_actions", true),
            renderOwnNotificationButtons = sp.getBoolean("render_own_notification_buttons", false),
            bannerBtnSizeDp = sp.getInt("banner_btn_size_dp", 34).coerceIn(26, 56),
            capsuleBtnSizeDp = sp.getInt("capsule_btn_size_dp", 40).coerceIn(32, 52),
            enableSystemStatusMonitor = sp.getBoolean("enable_system_status_monitor", false),
            onboardingCompleted = sp.getBoolean("onboarding_completed", false),
            antiResaleNoticeAckVersion = sp.getInt("anti_resale_notice_ack_version", 0),
            acceptedPolicyVersion = sp.getInt("accepted_policy_version", 0),
            showLaunchSplash = sp.getBoolean("show_launch_splash", true),
            sysContinuousMonitor = sp.getBoolean("sys_continuous_monitor", false),
            sysMonitorIntervalSec = sp.getInt("sys_monitor_interval_sec", 10).coerceIn(3, 60),
            sysCapsuleTitlePrefix = sp.getString("sys_capsule_title_prefix", "设备监控") ?: "设备监控",
            sysTriggerPowerChange = sp.getBoolean("sys_trigger_power_change", true),
            sysTriggerLowBattery = sp.getBoolean("sys_trigger_low_battery", true),
            sysLowBatteryThreshold = sp.getInt("sys_low_battery_threshold", 20).coerceIn(5, 50),
            sysTriggerThermalAlert = sp.getBoolean("sys_trigger_thermal_alert", true),
            sysThermalTempThresholdC = sp.getInt("sys_thermal_temp_threshold_c", 42).coerceIn(36, 52),
            sysTriggerRingerChange = sp.getBoolean("sys_trigger_ringer_change", true),
            sysTriggerNetworkChange = sp.getBoolean("sys_trigger_network_change", false),
            sysTriggerRefreshRateChange = sp.getBoolean("sys_trigger_refresh_rate_change", false),
            sysTriggerHighRam = sp.getBoolean("sys_trigger_high_ram", false),
            sysHighRamThresholdPercent = sp.getInt("sys_high_ram_threshold_percent", 85).coerceIn(60, 95),
            sysTriggerDozeChange = sp.getBoolean("sys_trigger_doze_change", false),
            sysTriggerAllBroadcasts = sp.getBoolean("sys_trigger_all_broadcasts", true),
            sysTriggerBluetooth = sp.getBoolean("sys_trigger_bluetooth", true),
            sysTriggerWifiAirplane = sp.getBoolean("sys_trigger_wifi_airplane", true),
            sysTriggerHotspot = sp.getBoolean("sys_trigger_hotspot", true),
            downloadProgressTitlePrefix = sp.getBoolean("download_progress_title_prefix", true),
            sysTriggerPowerSave = sp.getBoolean("sys_trigger_power_save", true),
            sysTriggerDnd = sp.getBoolean("sys_trigger_dnd", true),
            sysTriggerHeadsetAudio = sp.getBoolean("sys_trigger_headset_audio", true),
            sysTriggerSystemToggles = sp.getBoolean("sys_trigger_system_toggles", true),
            sysTriggerAppStorage = sp.getBoolean("sys_trigger_app_storage", true),
            sysShowBatteryCurrent = sp.getBoolean("sys_show_battery_current", true),
            sysShowTempThermal = sp.getBoolean("sys_show_temp_thermal", true),
            sysShowRam = sp.getBoolean("sys_show_ram", true),
            sysShowRefreshRate = sp.getBoolean("sys_show_refresh_rate", true),
            sysShowNetwork = sp.getBoolean("sys_show_network", false),
            sysShowDoze = sp.getBoolean("sys_show_doze", false),
            useCompactPillRemoteViews = sp.getBoolean("use_compact_pill_remote_views", true),
            pillTextSizeSp = sp.getFloat("pill_text_size_sp", 10f).coerceIn(8f, 14f),
            portraitPillMaxUnits = sp.getInt("portrait_pill_max_units", 30).coerceIn(12, 48),
            sysMonitorDualTextCarousel = sp.getBoolean("sys_monitor_dual_text_carousel", true),
            sysCapsuleBgHex = sp.getString("sys_capsule_bg_hex", "#FF0F172A") ?: "#FF0F172A",
            sysCapsuleTitleColorHex = sp.getString("sys_capsule_title_hex", "#FFF8FAFC") ?: "#FFF8FAFC",
            sysCapsuleDetailColorHex = sp.getString("sys_capsule_detail_hex", "#FF38BDF8") ?: "#FF38BDF8",
            sysCapsuleAlphaPercent = sp.getInt("sys_capsule_alpha_percent", 95).coerceIn(20, 100),
            sysCapsuleBrandColor = sp.getInt("sys_capsule_brand_color", 2).coerceIn(1, 12),
            enableMediaRecorderCapsule = sp.getBoolean("enable_media_recorder_capsule", true),
            interceptMediaPlayback = sp.getBoolean("intercept_media_playback", true),
            interceptRecorder = sp.getBoolean("intercept_recorder", true),
            mediaCapsuleAutoHideOnPause = sp.getBoolean("media_capsule_auto_hide_on_pause", false),
            useNativeSystemMediaCard = sp.getBoolean("use_native_system_media_card", false),
            showMediaMetadataLyricInCapsule = sp.getBoolean("show_media_metadata_lyric_in_capsule", false),
            navProvider = sp.getString("nav_provider", "amap") ?: "amap",
            navMode = sp.getString("nav_mode", "driving") ?: "driving",
            navAmapKey = sp.getString("nav_amap_key", "") ?: "",
            navTencentKey = sp.getString("nav_tencent_key", "") ?: "",
            navBaiduKey = sp.getString("nav_baidu_key", "") ?: "",
            navLastDestination = sp.getString("nav_last_destination", "") ?: "",
            enableUniversalBannerMode = sp.getBoolean("enable_universal_banner_mode", false),
            universalPillAnchor = sp.getString("universal_pill_anchor", "below_notch") ?: "below_notch",
            universalPillOffsetXPx = sp.getInt("universal_pill_offset_x_px", 0).coerceIn(-360, 360),
            universalPillOffsetYPx = sp.getInt("universal_pill_offset_y_px", 0).coerceIn(0, 240),
            enableBackgroundKeepAlive = sp.getBoolean("enable_background_keep_alive", true),
            bannerAnimationCurve = sp.getString("banner_animation_curve", CapsuleConfig.ANIM_CURVE_NONLINEAR_SPRING)
                ?: CapsuleConfig.ANIM_CURVE_NONLINEAR_SPRING,
            showLyricInUniversalMiniPill = sp.getBoolean("show_lyric_in_universal_mini_pill", true),
            navTtsAudioMode = sp.getString("nav_tts_audio_mode", CapsuleConfig.TTS_AUDIO_DUCK)
                ?: CapsuleConfig.TTS_AUDIO_DUCK,
            recordNotificationContentInLog = sp.getBoolean("record_notification_content_in_log", true),
            lockUniversalPillPosition = sp.getBoolean("lock_universal_pill_position", false),
            pillLockMode = sp.getString("pill_lock_mode", CapsuleConfig.PILL_LOCK_NONE) ?: CapsuleConfig.PILL_LOCK_NONE,
            appVisualStyle = sp.getString("app_visual_style", CapsuleConfig.VISUAL_STYLE_MD3_EXPRESSIVE)
                ?: CapsuleConfig.VISUAL_STYLE_MD3_EXPRESSIVE,
            liquidGlassOpacityPercent = sp.getInt("liquid_glass_opacity_percent", 78).coerceIn(0, 100),
            liquidGlassBevelDp = sp.getInt("liquid_glass_bevel_dp", 14).coerceIn(4, 28),
            liquidGlassSpecularPercent = sp.getInt("liquid_glass_specular_percent", 120).coerceIn(0, 250),
            miniPillFollowOverlayColors = sp.getBoolean("mini_pill_follow_overlay_colors", false),
            miniPillBgHex = sp.getString("mini_pill_bg_hex", sp.getString("overlay_banner_bg_hex", "#FF101816") ?: "#FF101816") ?: "#FF101816",
            miniPillTextColorHex = sp.getString("mini_pill_text_hex", sp.getString("overlay_banner_title_hex", "#FFFFFFFF") ?: "#FFFFFFFF") ?: "#FFFFFFFF",
            miniPillLyricColorHex = sp.getString("mini_pill_lyric_color_hex", sp.getString("overlay_banner_detail_hex", "#FF6EE7B7") ?: "#FF6EE7B7") ?: "#FF6EE7B7",
            miniPillAccentColorHex = sp.getString("mini_pill_accent_hex", sp.getString("overlay_banner_accent_hex", sp.getString("accent_color_hex", "#FF34D399") ?: "#FF34D399") ?: "#FF34D399") ?: "#FF34D399",
            miniPillAlphaPercent = sp.getInt("mini_pill_alpha_percent", sp.getInt("overlay_banner_alpha_percent", 92)).coerceIn(20, 100),
            overlayBannerBtnBgHex = sp.getString("overlay_banner_btn_bg_hex", sp.getString("btn_bg_hex", "#FF065F46") ?: "#FF065F46") ?: "#FF065F46",
            overlayBannerBtnTextHex = sp.getString("overlay_banner_btn_text_hex", "#FFFFFFFF") ?: "#FFFFFFFF",
            overlayBannerAccentHex = sp.getString("overlay_banner_accent_hex", sp.getString("accent_color_hex", "#FF34D399") ?: "#FF34D399") ?: "#FF34D399",
            liquidGlassBtnBgHex = sp.getString("lg_btn_bg_hex", "#FF1E293B") ?: "#FF1E293B",
            liquidGlassBtnTextHex = sp.getString("lg_btn_text_hex", "#FFFFFFFF") ?: "#FFFFFFFF",
            liquidGlassBtnBorderHex = sp.getString("lg_btn_border_hex", "#FFFFFFFF") ?: "#FFFFFFFF",
            liquidGlassBtnAlphaPercent = sp.getInt("lg_btn_alpha_percent", 78).coerceIn(25, 100),
            liquidGlassBtnBorderAlphaPercent = sp.getInt("lg_btn_border_alpha_percent", 48).coerceIn(0, 100),
            enableCustomVolumePanel = sp.getBoolean("enable_custom_volume_panel", false),
            volumePanelSide = sp.getString("volume_panel_side", "right") ?: "right",
            volumePanelOffsetYPercent = sp.getInt("volume_panel_offset_y_percent", 42).coerceIn(15, 80),
            volumePanelWidthDp = sp.getInt("volume_panel_width_dp", 34).coerceIn(18, 44),
            volumePanelLabelMode = sp.getString("volume_panel_label_mode", "auto")?.ifBlank { "auto" } ?: "auto",
            enableIdleWeatherCapsule = sp.getBoolean("enable_idle_weather_capsule", false),
            weatherRefreshIntervalMin = sp.getInt("weather_refresh_interval_min", 15).coerceIn(15, 120),
            weatherAutoLocation = sp.getBoolean("weather_auto_location", true),
            weatherManualLatLon = sp.getString("weather_manual_lat_lon", "").orEmpty(),
            weatherCaiyunToken = sp.getString("weather_caiyun_token", "").orEmpty(),
            weatherHideInLandscape = sp.getBoolean("weather_hide_in_landscape", true),
            weatherRainInterruptAlert = sp.getBoolean("weather_rain_interrupt_alert", true),
            weatherAlertRepeatIntervalMin = sp.getInt("weather_alert_repeat_interval_min", 60).coerceIn(15, 360),
            weatherAlertSingleDurationSec = sp.getInt("weather_alert_single_duration_sec", 5).coerceIn(3, 12),
            weatherAlertMultiGapSec = sp.getInt("weather_alert_multi_gap_sec", 1).coerceIn(0, 10),
            liquidGlassSolidNavBar = sp.getBoolean("liquid_glass_solid_nav_bar", false),
            liquidGlassBlurRadiusDp = sp.getInt("liquid_glass_blur_radius_dp", 32).coerceIn(0, 60),
            liquidGlassDispersionPercent = sp.getInt("liquid_glass_dispersion_percent", 135).coerceIn(0, 250),
            enableEdgeSideVolume = sp.getBoolean("enable_edge_side_volume", false),
            edgeSideVolumeSide = sp.getString("edge_side_volume_side", "right") ?: "right",
            edgeSideVolumeOffsetYPercent = sp.getInt("edge_side_volume_offset_y_percent", 30).coerceIn(15, 75),
            edgeSideVolumeWidthDp = sp.getInt("edge_side_volume_width_dp", 36).coerceIn(14, 56),
            edgeSideVolumeHeightDp = sp.getInt("edge_side_volume_height_dp", 240).coerceIn(120, 320),
            edgeSideVolumeInsetDp = sp.getInt("edge_side_volume_inset_dp", 0).coerceIn(0, 12),
            edgeSideVolumeHoldWake = sp.getBoolean("edge_side_volume_hold_wake", false),
            edgeSideVolumeDisableInLandscape = sp.getBoolean("edge_side_volume_disable_in_landscape", true),
            edgeSideVolumeShowHint = sp.getBoolean("edge_side_volume_show_hint", false),
            edgeSideVolumeRequireSlideToWake = sp.getBoolean("edge_side_volume_require_slide_to_wake", false),
            edgeSideVolumeSlideThresholdDp = sp.getInt("edge_side_volume_slide_threshold_dp", 14).coerceIn(2, 36),
            urgentNotifInterruptMode = sp.getString("urgent_notif_interrupt_mode", "expanded") ?: "expanded",
            normalNotifInterruptMode = sp.getString("normal_notif_interrupt_mode", "expanded") ?: "expanded",
            lowNotifInterruptMode = sp.getString("low_notif_interrupt_mode", "mini_pill") ?: "mini_pill",
            systemStatusInterruptMode = sp.getString("system_status_interrupt_mode", "expanded") ?: "expanded",
            urgentMiniPillDurationSec = sp.getInt("urgent_mini_pill_duration_sec", 6).coerceIn(2, 15),
            normalMiniPillDurationSec = sp.getInt("normal_mini_pill_duration_sec", 4).coerceIn(2, 12),
            lowMiniPillDurationSec = sp.getInt("low_mini_pill_duration_sec", 3).coerceIn(1, 10),
            systemStatusMiniPillDurationSec = sp.getInt("system_status_mini_pill_duration_sec", 4).coerceIn(2, 12),
            miniPillShowTierAccentBorder = sp.getBoolean("mini_pill_show_tier_accent_border", true),
            miniPillAllowClickExpand = sp.getBoolean("mini_pill_allow_click_expand", true),
            miniPillClickDirectOpenApp = sp.getBoolean("mini_pill_click_direct_open_app", false),
            enableAccessibilityAutoHeal = sp.getBoolean("enable_accessibility_auto_heal", true),
            liquidGlassAmbientRefraction = sp.getBoolean("liquid_glass_ambient_refraction", true),
            liquidGlassLowPowerNoHwBlur = sp.getBoolean("liquid_glass_low_power_no_hw_blur", false),
            showPillLockToastHint = sp.getBoolean("show_pill_lock_toast_hint", true),
            pillLongPressLockMs = sp.getInt("pill_long_press_lock_ms", 1200).coerceIn(500, 4000),
            pillDoubleTapWindowMs = sp.getInt("pill_double_tap_window_ms", 250).coerceIn(120, 500),
            enableSmartCodeCapsule = sp.getBoolean("enable_smart_code_capsule", true),
            smartCodeAutoCopyOtp = sp.getBoolean("smart_code_auto_copy_otp", false),
            smartCodePinPickupPill = sp.getBoolean("smart_code_pin_pickup_pill", true),
            navSafetyAcknowledged = sp.getBoolean("nav_safety_acknowledged", false),
            universalUseA11yTopOverlay = sp.getBoolean("universal_use_a11y_top_overlay", false),
            edgeSideVolumeDoubleTapMs = sp.getInt("edge_side_volume_double_tap_ms", 300).coerceIn(150, 550),
            edgeSideVolumeInstantTapPassthrough = sp.getBoolean("edge_side_volume_instant_tap_passthrough", true),
            edgeSideVolumeDoubleTapMinMs = sp.getInt("edge_side_volume_double_tap_min_ms", 50).coerceIn(0, 240),
            miniPillLongTextMode = sp.getString("mini_pill_long_text_mode", "horizontal") ?: "horizontal",
            edgeSideVolumeLongPressYieldSec = sp.getInt("edge_side_volume_long_press_yield_sec", 6).coerceIn(3, 15),
            edgeSideVolumeBypassPackages = sp.getStringSet("edge_side_volume_bypass_packages", emptySet())?.toSet() ?: emptySet()
        )
        memoryCache = loaded
        return loaded
    }

    fun save(config: CapsuleConfig) {
        memoryCache = config
        sp.edit()
            .putString("business_name", config.businessName)
            .putString("main_text", config.mainText)
            .putString("sub_text", config.subText)
            .putString("template", config.template)
            .putInt("brand_color", config.brandColor)
            .putBoolean("enable_timer", config.enableTimer)
            .putInt("timer_minutes", config.timerMinutes)
            .putInt("refresh_interval_sec", config.refreshIntervalSec)
            .putBoolean("enable_capsule_engine", config.enableCapsuleEngine)
            .putBoolean("auto_mirror_notifications", config.autoMirrorNotifications)
            .putBoolean("ignore_ongoing_in_auto", config.ignoreOngoingInAutoMode)
            .putInt("auto_throttle_interval_sec", config.autoThrottleIntervalSec.coerceIn(1, 60))
            .putBoolean("whitelist_only_in_auto", config.whitelistOnlyInAutoMode)
            .putStringSet("auto_whitelist_packages", HashSet(config.autoWhitelistPackages))
            .putBoolean("capsule_auto_dismiss", config.capsuleAutoDismiss)
            .putInt("capsule_hold_duration_sec", config.capsuleHoldDurationSec.coerceIn(2, 60))
            .putString("manual_icon_preset", config.manualIconPreset)
            .putBoolean("capsule_follow_banner_style", config.capsuleFollowBannerStyle)
            .putString("capsule_acquire_mode", config.capsuleAcquireMode)
            .putString("capsule_delivery_mode", config.capsuleDeliveryMode)
            .putInt("min_channel_importance", config.minChannelImportance.coerceIn(NotificationManager.IMPORTANCE_LOW, NotificationManager.IMPORTANCE_HIGH))
            .putBoolean("auto_launch_call_fullscreen", config.autoLaunchCallFullScreen)
            .putBoolean("capsule_quiet_channel_when_banner_on", config.capsuleQuietChannelWhenBannerOn)
            .putBoolean("enable_overlay_banner", config.enableOverlayBanner)
            .putBoolean("banner_ignore_ongoing", config.bannerIgnoreOngoing)
            .putBoolean("suppress_system_heads_up", config.suppressSystemHeadsUp)
            .putInt("overlay_banner_duration_sec", config.overlayBannerDurationSec.coerceIn(2, 30))
            .putBoolean("pin_important_banner_to_pill", config.pinImportantBannerToPill)
            .putBoolean("auto_switch_dual_media_fg", config.autoSwitchDualMediaByForeground)
            .putBoolean("custom_lrc_source_enabled", config.customLrcSourceEnabled)
            .putStringSet("selected_lrc_sources", config.selectedLrcSources)
            .putInt("overlay_banner_offset_x_px", config.overlayBannerOffsetXPx.coerceIn(-240, 240))
            .putInt("overlay_banner_offset_y_px", config.overlayBannerOffsetYPx.coerceIn(-120, 360))
            .putInt("overlay_banner_padding_v_px", config.overlayBannerPaddingVPx.coerceIn(8, 120))
            .putInt("landscape_banner_width_percent", config.landscapeBannerWidthPercent.coerceIn(32, 75))
            .putInt("landscape_banner_offset_x_px", config.landscapeBannerOffsetXPx.coerceIn(-400, 400))
            .putInt("landscape_banner_offset_y_px", config.landscapeBannerOffsetYPx.coerceIn(0, 240))
            .putInt("landscape_banner_padding_v_px", config.landscapeBannerPaddingVPx.coerceIn(6, 60))
            .putInt("portrait_capsule_offset_x_px", config.portraitCapsuleOffsetXPx.coerceIn(-120, 120))
            .putInt("portrait_capsule_offset_y_px", config.portraitCapsuleOffsetYPx.coerceIn(-60, 140))
            .putInt("landscape_capsule_offset_x_px", config.landscapeCapsuleOffsetXPx.coerceIn(-160, 160))
            .putInt("landscape_capsule_offset_y_px", config.landscapeCapsuleOffsetYPx.coerceIn(-40, 120))
            .putString("overlay_banner_bg_hex", config.overlayBannerBgHex)
            .putString("overlay_banner_title_hex", config.overlayBannerTitleColorHex)
            .putString("overlay_banner_detail_hex", config.overlayBannerDetailColorHex)
            .putInt("overlay_banner_alpha_percent", config.overlayBannerAlphaPercent.coerceIn(20, 100))
            .putString("card_layout_style", config.cardLayoutStyle)
            .putString("card_bg_hex", config.cardBgHex)
            .putInt("card_bg_alpha_percent", config.cardBgAlphaPercent.coerceIn(0, 100))
            .putInt("card_bg_grayscale_percent", config.cardBgGrayscalePercent.coerceIn(0, 100))
            .putBoolean("compact_bg_follow_system_glass", config.compactBgFollowSystemGlass)
            .putString("title_color_hex", config.titleColorHex)
            .putString("detail_color_hex", config.detailColorHex)
            .putString("btn_bg_hex", config.btnBgHex)
            .putString("accent_color_hex", config.accentColorHex)
            .putFloat("title_size_sp", config.titleSizeSp)
            .putFloat("detail_size_sp", config.detailSizeSp)
            .putFloat("btn_size_sp", config.btnSizeSp)
            .putFloat("banner_lyric_text_size_px", config.bannerLyricTextSizePx.coerceIn(20f, 72f))
            .putFloat("capsule_lyric_text_size_px", config.capsuleLyricTextSizePx.coerceIn(16f, 56f))
            .putBoolean("show_accent_bar", config.showAccentBar)
            .putBoolean("show_timestamp", config.showTimestamp)
            .putBoolean("show_actions", config.showActions)
            .putBoolean("render_own_notification_buttons", config.renderOwnNotificationButtons)
            .putInt("banner_btn_size_dp", config.bannerBtnSizeDp.coerceIn(26, 56))
            .putInt("capsule_btn_size_dp", config.capsuleBtnSizeDp.coerceIn(32, 52))
            .putBoolean("enable_system_status_monitor", config.enableSystemStatusMonitor)
            .putBoolean("onboarding_completed", config.onboardingCompleted)
            .putInt("anti_resale_notice_ack_version", config.antiResaleNoticeAckVersion)
            .putInt("accepted_policy_version", config.acceptedPolicyVersion)
            .putBoolean("show_launch_splash", config.showLaunchSplash)
            .putBoolean("sys_continuous_monitor", config.sysContinuousMonitor)
            .putInt("sys_monitor_interval_sec", config.sysMonitorIntervalSec.coerceIn(3, 60))
            .putString("sys_capsule_title_prefix", config.sysCapsuleTitlePrefix)
            .putBoolean("sys_trigger_power_change", config.sysTriggerPowerChange)
            .putBoolean("sys_trigger_low_battery", config.sysTriggerLowBattery)
            .putInt("sys_low_battery_threshold", config.sysLowBatteryThreshold.coerceIn(5, 50))
            .putBoolean("sys_trigger_thermal_alert", config.sysTriggerThermalAlert)
            .putInt("sys_thermal_temp_threshold_c", config.sysThermalTempThresholdC.coerceIn(36, 52))
            .putBoolean("sys_trigger_ringer_change", config.sysTriggerRingerChange)
            .putBoolean("sys_trigger_network_change", config.sysTriggerNetworkChange)
            .putBoolean("sys_trigger_refresh_rate_change", config.sysTriggerRefreshRateChange)
            .putBoolean("sys_trigger_high_ram", config.sysTriggerHighRam)
            .putInt("sys_high_ram_threshold_percent", config.sysHighRamThresholdPercent.coerceIn(60, 95))
            .putBoolean("sys_trigger_doze_change", config.sysTriggerDozeChange)
            .putBoolean("sys_trigger_all_broadcasts", config.sysTriggerAllBroadcasts)
            .putBoolean("sys_trigger_bluetooth", config.sysTriggerBluetooth)
            .putBoolean("sys_trigger_wifi_airplane", config.sysTriggerWifiAirplane)
            .putBoolean("sys_trigger_hotspot", config.sysTriggerHotspot)
            .putBoolean("download_progress_title_prefix", config.downloadProgressTitlePrefix)
            .putBoolean("sys_trigger_power_save", config.sysTriggerPowerSave)
            .putBoolean("sys_trigger_dnd", config.sysTriggerDnd)
            .putBoolean("sys_trigger_headset_audio", config.sysTriggerHeadsetAudio)
            .putBoolean("sys_trigger_system_toggles", config.sysTriggerSystemToggles)
            .putBoolean("sys_trigger_app_storage", config.sysTriggerAppStorage)
            .putBoolean("sys_show_battery_current", config.sysShowBatteryCurrent)
            .putBoolean("sys_show_temp_thermal", config.sysShowTempThermal)
            .putBoolean("sys_show_ram", config.sysShowRam)
            .putBoolean("sys_show_refresh_rate", config.sysShowRefreshRate)
            .putBoolean("sys_show_network", config.sysShowNetwork)
            .putBoolean("sys_show_doze", config.sysShowDoze)
            .putBoolean("use_compact_pill_remote_views", config.useCompactPillRemoteViews)
            .putFloat("pill_text_size_sp", config.pillTextSizeSp.coerceIn(8f, 14f))
            .putInt("portrait_pill_max_units", config.portraitPillMaxUnits.coerceIn(12, 48))
            .putBoolean("sys_monitor_dual_text_carousel", config.sysMonitorDualTextCarousel)
            .putString("sys_capsule_bg_hex", config.sysCapsuleBgHex)
            .putString("sys_capsule_title_hex", config.sysCapsuleTitleColorHex)
            .putString("sys_capsule_detail_hex", config.sysCapsuleDetailColorHex)
            .putInt("sys_capsule_alpha_percent", config.sysCapsuleAlphaPercent.coerceIn(20, 100))
            .putInt("sys_capsule_brand_color", config.sysCapsuleBrandColor.coerceIn(1, 12))
            .putBoolean("enable_media_recorder_capsule", config.enableMediaRecorderCapsule)
            .putBoolean("intercept_media_playback", config.interceptMediaPlayback)
            .putBoolean("intercept_recorder", config.interceptRecorder)
            .putBoolean("media_capsule_auto_hide_on_pause", config.mediaCapsuleAutoHideOnPause)
            .putBoolean("use_native_system_media_card", config.useNativeSystemMediaCard)
            .putBoolean("show_media_metadata_lyric_in_capsule", config.showMediaMetadataLyricInCapsule)
            .putString("nav_provider", config.navProvider)
            .putString("nav_mode", config.navMode)
            .putString("nav_amap_key", config.navAmapKey)
            .putString("nav_tencent_key", config.navTencentKey)
            .putString("nav_baidu_key", config.navBaiduKey)
            .putString("nav_last_destination", config.navLastDestination)
            .putBoolean("enable_universal_banner_mode", config.enableUniversalBannerMode)
            .putString("universal_pill_anchor", config.universalPillAnchor)
            .putInt("universal_pill_offset_x_px", config.universalPillOffsetXPx.coerceIn(-360, 360))
            .putInt("universal_pill_offset_y_px", config.universalPillOffsetYPx.coerceIn(0, 240))
            .putBoolean("enable_background_keep_alive", config.enableBackgroundKeepAlive)
            .putString("banner_animation_curve", config.bannerAnimationCurve)
            .putBoolean("show_lyric_in_universal_mini_pill", config.showLyricInUniversalMiniPill)
            .putString("nav_tts_audio_mode", config.navTtsAudioMode)
            .putBoolean("record_notification_content_in_log", config.recordNotificationContentInLog)
            .putBoolean("lock_universal_pill_position", config.lockUniversalPillPosition)
            .putString("pill_lock_mode", config.pillLockMode)
            .putString("app_visual_style", config.appVisualStyle)
            .putInt("liquid_glass_opacity_percent", config.liquidGlassOpacityPercent.coerceIn(0, 100))
            .putInt("liquid_glass_bevel_dp", config.liquidGlassBevelDp.coerceIn(4, 28))
            .putInt("liquid_glass_specular_percent", config.liquidGlassSpecularPercent.coerceIn(0, 250))
            .putBoolean("mini_pill_follow_overlay_colors", config.miniPillFollowOverlayColors)
            .putString("mini_pill_bg_hex", config.miniPillBgHex)
            .putString("mini_pill_text_hex", config.miniPillTextColorHex)
            .putString("mini_pill_lyric_color_hex", config.miniPillLyricColorHex)
            .putString("mini_pill_accent_hex", config.miniPillAccentColorHex)
            .putInt("mini_pill_alpha_percent", config.miniPillAlphaPercent.coerceIn(20, 100))
            .putString("overlay_banner_btn_bg_hex", config.overlayBannerBtnBgHex)
            .putString("overlay_banner_btn_text_hex", config.overlayBannerBtnTextHex)
            .putString("overlay_banner_accent_hex", config.overlayBannerAccentHex)
            .putString("lg_btn_bg_hex", config.liquidGlassBtnBgHex)
            .putString("lg_btn_text_hex", config.liquidGlassBtnTextHex)
            .putString("lg_btn_border_hex", config.liquidGlassBtnBorderHex)
            .putInt("lg_btn_alpha_percent", config.liquidGlassBtnAlphaPercent.coerceIn(25, 100))
            .putInt("lg_btn_border_alpha_percent", config.liquidGlassBtnBorderAlphaPercent.coerceIn(0, 100))
            .putBoolean("enable_custom_volume_panel", config.enableCustomVolumePanel)
            .putString("volume_panel_side", config.volumePanelSide)
            .putInt("volume_panel_offset_y_percent", config.volumePanelOffsetYPercent.coerceIn(15, 80))
            .putInt("volume_panel_width_dp", config.volumePanelWidthDp.coerceIn(18, 44))
            .putString("volume_panel_label_mode", config.volumePanelLabelMode)
            .putBoolean("enable_idle_weather_capsule", config.enableIdleWeatherCapsule)
            .putInt("weather_refresh_interval_min", config.weatherRefreshIntervalMin.coerceIn(15, 120))
            .putBoolean("weather_auto_location", config.weatherAutoLocation)
            .putString("weather_manual_lat_lon", config.weatherManualLatLon)
            .putString("weather_caiyun_token", config.weatherCaiyunToken)
            .putBoolean("weather_hide_in_landscape", config.weatherHideInLandscape)
            .putBoolean("weather_rain_interrupt_alert", config.weatherRainInterruptAlert)
            .putInt("weather_alert_repeat_interval_min", config.weatherAlertRepeatIntervalMin.coerceIn(15, 360))
            .putInt("weather_alert_single_duration_sec", config.weatherAlertSingleDurationSec.coerceIn(3, 12))
            .putInt("weather_alert_multi_gap_sec", config.weatherAlertMultiGapSec.coerceIn(0, 10))
            .putBoolean("liquid_glass_solid_nav_bar", config.liquidGlassSolidNavBar)
            .putInt("liquid_glass_blur_radius_dp", config.liquidGlassBlurRadiusDp.coerceIn(0, 60))
            .putInt("liquid_glass_dispersion_percent", config.liquidGlassDispersionPercent.coerceIn(0, 250))
            .putBoolean("enable_edge_side_volume", config.enableEdgeSideVolume)
            .putString("edge_side_volume_side", config.edgeSideVolumeSide)
            .putInt("edge_side_volume_offset_y_percent", config.edgeSideVolumeOffsetYPercent.coerceIn(15, 75))
            .putInt("edge_side_volume_width_dp", config.edgeSideVolumeWidthDp.coerceIn(14, 56))
            .putInt("edge_side_volume_height_dp", config.edgeSideVolumeHeightDp.coerceIn(120, 320))
            .putInt("edge_side_volume_inset_dp", config.edgeSideVolumeInsetDp.coerceIn(0, 12))
            .putBoolean("edge_side_volume_hold_wake", config.edgeSideVolumeHoldWake)
            .putBoolean("edge_side_volume_disable_in_landscape", config.edgeSideVolumeDisableInLandscape)
            .putBoolean("edge_side_volume_show_hint", config.edgeSideVolumeShowHint)
            .putBoolean("edge_side_volume_require_slide_to_wake", config.edgeSideVolumeRequireSlideToWake)
            .putInt("edge_side_volume_slide_threshold_dp", config.edgeSideVolumeSlideThresholdDp.coerceIn(2, 36))
            .putString("urgent_notif_interrupt_mode", config.urgentNotifInterruptMode)
            .putString("normal_notif_interrupt_mode", config.normalNotifInterruptMode)
            .putString("low_notif_interrupt_mode", config.lowNotifInterruptMode)
            .putString("system_status_interrupt_mode", config.systemStatusInterruptMode)
            .putInt("urgent_mini_pill_duration_sec", config.urgentMiniPillDurationSec.coerceIn(2, 15))
            .putInt("normal_mini_pill_duration_sec", config.normalMiniPillDurationSec.coerceIn(2, 12))
            .putInt("low_mini_pill_duration_sec", config.lowMiniPillDurationSec.coerceIn(1, 10))
            .putInt("system_status_mini_pill_duration_sec", config.systemStatusMiniPillDurationSec.coerceIn(2, 12))
            .putBoolean("mini_pill_show_tier_accent_border", config.miniPillShowTierAccentBorder)
            .putBoolean("mini_pill_allow_click_expand", config.miniPillAllowClickExpand)
            .putBoolean("mini_pill_click_direct_open_app", config.miniPillClickDirectOpenApp)
            .putBoolean("enable_accessibility_auto_heal", config.enableAccessibilityAutoHeal)
            .putBoolean("liquid_glass_ambient_refraction", config.liquidGlassAmbientRefraction)
            .putBoolean("liquid_glass_low_power_no_hw_blur", config.liquidGlassLowPowerNoHwBlur)
            .putBoolean("show_pill_lock_toast_hint", config.showPillLockToastHint)
            .putInt("pill_long_press_lock_ms", config.pillLongPressLockMs.coerceIn(500, 4000))
            .putInt("pill_double_tap_window_ms", config.pillDoubleTapWindowMs.coerceIn(120, 500))
            .putBoolean("enable_smart_code_capsule", config.enableSmartCodeCapsule)
            .putBoolean("smart_code_auto_copy_otp", config.smartCodeAutoCopyOtp)
            .putBoolean("smart_code_pin_pickup_pill", config.smartCodePinPickupPill)
            .putBoolean("nav_safety_acknowledged", config.navSafetyAcknowledged)
            .putBoolean("universal_use_a11y_top_overlay", config.universalUseA11yTopOverlay)
            .putInt("edge_side_volume_double_tap_ms", config.edgeSideVolumeDoubleTapMs.coerceIn(150, 550))
            .putBoolean("edge_side_volume_instant_tap_passthrough", config.edgeSideVolumeInstantTapPassthrough)
            .putInt("edge_side_volume_double_tap_min_ms", config.edgeSideVolumeDoubleTapMinMs.coerceIn(0, 240))
            .putString("mini_pill_long_text_mode", config.miniPillLongTextMode)
            .putInt("edge_side_volume_long_press_yield_sec", config.edgeSideVolumeLongPressYieldSec.coerceIn(3, 15))
            .putStringSet("edge_side_volume_bypass_packages", config.edgeSideVolumeBypassPackages.toSet())
            .apply()
    }
}
