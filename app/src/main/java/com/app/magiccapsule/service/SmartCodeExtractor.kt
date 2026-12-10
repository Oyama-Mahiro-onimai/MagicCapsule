package com.app.magiccapsule.service

/**
 * 纯本地零依赖智能提码引擎（验证码 / 取件码 / 取餐码）：
 * - 全文扫描 Notification EXTRA_BIG_TEXT，解决验证码位于短信中后段被胶囊截断的问题
 * - 自动剥离 106xxx 等无意义端口长号码，提取【签名】或品牌名
 * - 零外部库、零联网、零截屏读屏，严格守住本地隐私底线
 */
object SmartCodeExtractor {

    enum class CodeKind(val label: String, val shortTag: String) {
        OTP("验证码", "码"),
        PICKUP("取件码", "取件"),
        MEAL("取餐码", "取餐")
    }

    data class ExtractedCode(
        val kind: CodeKind,
        val code: String,
        val brand: String,
        val compactTitle: String,
        val compactText: String,
        val pillDisplay: String
    )

    private val NUMERIC_SENDER_REGEX = Regex("^[+\\d\\s\\-()]{5,}$")
    private val SIGNATURE_REGEX = Regex("[【\\[]([^】\\]]{1,16})[】\\]]")

    private val GENERIC_SIGNATURES = setOf(
        "短信", "信息", "通知", "提醒", "服务通知", "系统通知", "重要", "提示", "消息"
    )

    private val PICKUP_KEYWORD_REGEX = Regex(
        "取件码|提货码|取货码|取件凭|取件号|快递柜|菜鸟|丰巢|兔喜|妈妈驿站|驿站|近邻宝|小兵驿站|快宝|熊猫快收|已到站|已入柜|包裹已到达|代收点|货架号"
    )

    private val MEAL_KEYWORD_REGEX = Regex(
        "取餐码|取茶码|取饮码|取餐号|凭号取餐|出餐|请取餐|制作完成|备餐完成|已出餐|餐号"
    )

    private val OTP_KEYWORD_REGEX = Regex(
        "验证码|校验码|动态码|安全码|登录码|确认码|随机码|短信码|一次性密码|动态密码|verification\\s*code|security\\s*code|passcode|\\botp\\b",
        RegexOption.IGNORE_CASE
    )

    private val KNOWN_BRANDS = listOf(
        "菜鸟驿站", "菜鸟", "丰巢", "兔喜生活", "兔喜", "妈妈驿站", "顺丰速运", "顺丰",
        "京东快递", "京东", "中通", "圆通", "申通", "韵达", "极兔", "邮政", "EMS",
        "瑞幸咖啡", "瑞幸", "星巴克", "蜜雪冰城", "霸王茶姬", "喜茶", "奈雪的茶", "奈雪",
        "古茗", "茶百道", "库迪咖啡", "库迪", "沪上阿姨", "一点点", "肯德基", "麦当劳",
        "汉堡王", "塔斯汀", "华莱士", "必胜客", "美团", "饿了么"
    )

    // 多段式驿站货架码，如 12-3-4567、3-2-108、A1-2-304
    private val PICKUP_HYPHEN_REGEX = Regex("(?<![A-Za-z0-9\\-])([A-Za-z]?\\d{1,3}(?:[-—]\\d{1,4}){1,3})(?![A-Za-z0-9\\-])")
    // 字母+数字货架/柜码，如 A0812、B-1024
    private val PICKUP_ALPHA_NUM_REGEX = Regex("(?<![A-Za-z0-9])([A-Za-z]{1,2}-?\\d{3,6})(?![A-Za-z0-9])")
    // 关键词紧邻取件码
    private val PICKUP_ANCHORED_REGEX = Regex(
        "(?:取件码|提货码|取货码|取件凭|取件号|凭|密码|货架号?)[是为：:\\s【\\[#]*([A-Za-z0-9]{1,3}(?:[-—][A-Za-z0-9]{1,4}){1,3}|[A-Za-z]{0,2}\\d{4,8})"
    )

    // 关键词紧邻取餐码
    private val MEAL_ANCHORED_REGEX = Regex(
        "(?:取餐码|取茶码|取饮码|取餐号|餐号|号牌|凭号)[是为：:\\s【\\[#]*([A-Za-z]{0,2}-?\\d{2,6})"
    )
    private val MEAL_ALPHA_CODE_REGEX = Regex("(?<![A-Za-z0-9])([A-Za-z]{1,2}-?\\d{2,5})(?![A-Za-z0-9])")

    // 验证码候选（4~8位纯数字，或含数字的4~6位字母数字组合）
    private val OTP_TOKEN_REGEX = Regex("(?<![A-Za-z0-9.])([0-9]{4,8}|(?=[A-Z0-9]{4,6}\\b)(?=.*[0-9])(?=.*[A-Z])[A-Z0-9]{4,6})(?![A-Za-z0-9.])")
    private val OTP_BAD_SUFFIX_REGEX = Regex("^\\s*(?:元|块|分|分钟|小时|秒|天|日|月|年|%|折|GB|MB|KB|次|条|人|台|件)")
    private val OTP_BAD_PREFIX_REGEX = Regex("(?:满|减|￥|¥|\\$|余额|金额|尾号|后四位|消费|扣款|支付|热线|客服|电话|致电)\\s*$")

    fun extract(title: String, text: String, appName: String): ExtractedCode? {
        val cleanTitle = title.trim()
        val cleanText = text.trim()
        if (cleanTitle.isBlank() && cleanText.isBlank()) return null

        val body = if (cleanText.isNotBlank()) cleanText else cleanTitle
        val full = if (cleanTitle.isNotBlank() && cleanText.isNotBlank()) "$cleanTitle $cleanText" else body

        // 1. 优先识别取件码（防止 12-3-4567 被验证码规则截断）
        if (PICKUP_KEYWORD_REGEX.containsMatchIn(full)) {
            val pickupCode = extractPickupCode(body) ?: extractPickupCode(full)
            if (pickupCode != null) {
                val brand = resolveBrand(cleanTitle, cleanText, appName, CodeKind.PICKUP)
                return buildResult(CodeKind.PICKUP, pickupCode, brand, body)
            }
        }

        // 2. 识别取餐码 / 取茶码
        if (MEAL_KEYWORD_REGEX.containsMatchIn(full)) {
            val mealCode = extractMealCode(body) ?: extractMealCode(full)
            if (mealCode != null) {
                val brand = resolveBrand(cleanTitle, cleanText, appName, CodeKind.MEAL)
                return buildResult(CodeKind.MEAL, mealCode, brand, body)
            }
        }

        // 3. 识别验证码（支持位于短信开头、中段、末尾任意位置）
        if (OTP_KEYWORD_REGEX.containsMatchIn(full)) {
            val otpCode = extractOtpCode(body) ?: extractOtpCode(full)
            if (otpCode != null) {
                val brand = resolveBrand(cleanTitle, cleanText, appName, CodeKind.OTP)
                return buildResult(CodeKind.OTP, otpCode, brand, body)
            }
        }

        return null
    }

    private fun extractPickupCode(source: String): String? {
        PICKUP_HYPHEN_REGEX.findAll(source).forEach { m ->
            val candidate = m.groupValues[1].replace('—', '-')
            if (!looksLikeDate(candidate)) return candidate
        }
        PICKUP_ANCHORED_REGEX.find(source)?.let { m ->
            val candidate = m.groupValues[1].replace('—', '-')
            if (!looksLikePhoneOrDate(candidate)) return candidate
        }
        PICKUP_ALPHA_NUM_REGEX.findAll(source).forEach { m ->
            val candidate = m.groupValues[1]
            if (!looksLikePhoneOrDate(candidate)) return candidate
        }
        return null
    }

    private fun extractMealCode(source: String): String? {
        MEAL_ANCHORED_REGEX.find(source)?.let { m ->
            val candidate = m.groupValues[1]
            if (!looksLikePhoneOrDate(candidate)) return candidate
        }
        MEAL_ALPHA_CODE_REGEX.findAll(source).forEach { m ->
            val candidate = m.groupValues[1]
            if (!looksLikePhoneOrDate(candidate)) return candidate
        }
        return null
    }

    private fun extractOtpCode(source: String): String? {
        val keywordMatches = OTP_KEYWORD_REGEX.findAll(source).toList()
        if (keywordMatches.isEmpty()) return null

        var bestCode: String? = null
        var bestScore = Int.MAX_VALUE

        OTP_TOKEN_REGEX.findAll(source).forEach { m ->
            val token = m.groupValues[1]
            if (looksLikePhoneOrDate(token)) return@forEach

            val start = m.range.first
            val end = m.range.last + 1
            val before = source.substring((start - 8).coerceAtLeast(0), start)
            val after = source.substring(end, (end + 8).coerceAtMost(source.length))

            if (OTP_BAD_SUFFIX_REGEX.containsMatchIn(after)) return@forEach
            if (OTP_BAD_PREFIX_REGEX.containsMatchIn(before)) return@forEach

            // 忽略明显年份（如 2026）
            if (token.length == 4 && token.startsWith("20") && (after.startsWith("-") || after.startsWith("/") || after.startsWith("年"))) {
                return@forEach
            }

            // 计算到最近验证码关键词的距离；紧跟关键词之后的候选给予额外加权
            var minDist = Int.MAX_VALUE
            for (kw in keywordMatches) {
                val dist = when {
                    start >= kw.range.last -> (start - kw.range.last)
                    kw.range.first >= end -> (kw.range.first - end) + 6
                    else -> 0
                }
                if (dist < minDist) minDist = dist
            }

            // 常见 6 位 / 4 位验证码轻微优先于 7-8 位
            val lenBias = when (token.length) {
                6 -> 0
                4 -> 1
                5 -> 2
                else -> 4
            }
            val score = minDist * 10 + lenBias
            if (score < bestScore) {
                bestScore = score
                bestCode = token
            }
        }
        return bestCode
    }

    private fun resolveBrand(title: String, text: String, appName: String, kind: CodeKind): String {
        val sigText = SIGNATURE_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (sigText.isNotBlank() && sigText !in GENERIC_SIGNATURES && !NUMERIC_SENDER_REGEX.matches(sigText)) {
            return sigText.take(10)
        }
        val sigTitle = SIGNATURE_REGEX.find(title)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (sigTitle.isNotBlank() && sigTitle !in GENERIC_SIGNATURES && !NUMERIC_SENDER_REGEX.matches(sigTitle)) {
            return sigTitle.take(10)
        }
        val combined = "$title $text"
        KNOWN_BRANDS.firstOrNull { combined.contains(it) }?.let { return it }
        if (title.isNotBlank() && !NUMERIC_SENDER_REGEX.matches(title)) {
            return title.take(10)
        }
        val cleanApp = appName.trim()
        if (cleanApp.isNotBlank() && cleanApp !in setOf("信息", "短信", "Messaging", "Messages")) {
            return cleanApp.take(10)
        }
        return kind.label
    }

    private fun buildResult(kind: CodeKind, code: String, brand: String, body: String): ExtractedCode {
        val compactTitle = if (brand == kind.label) kind.label else "$brand · ${kind.label}"
        val cleanedBody = body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        val compactText = "${kind.label}：$code\n$cleanedBody"
        val pillDisplay = when (kind) {
            CodeKind.OTP -> if (brand == kind.label) "验证码 $code" else "$brand · $code"
            CodeKind.PICKUP -> if (brand == kind.label) "取件 $code" else "$brand · 取件 $code"
            CodeKind.MEAL -> if (brand == kind.label) "取餐 $code" else "$brand · 取餐 $code"
        }
        return ExtractedCode(
            kind = kind,
            code = code,
            brand = brand,
            compactTitle = compactTitle,
            compactText = compactText,
            pillDisplay = pillDisplay
        )
    }

    private fun looksLikeDate(s: String): Boolean {
        return Regex("^20\\d{2}-\\d{1,2}-\\d{1,2}$").matches(s) ||
            Regex("^\\d{2}-\\d{2}-\\d{2}$").matches(s)
    }

    private fun looksLikePhoneOrDate(s: String): Boolean {
        if (looksLikeDate(s)) return true
        val digits = s.filter { it.isDigit() }
        if (digits.length >= 11 && digits.startsWith("1")) return true
        if (digits.length >= 9 && digits.startsWith("106")) return true
        return false
    }
}
