package ps.mgtik.hotspot.domain.advertising

/**
 * AdValidator - الحارس الوحيد قبل التوليد: المولّد [AdRenderer] يفترض أن [validate] أعادت قائمة فارغة، ولا شيء يصل إلى CSS/HTML/JS إلا بعده.
 * قاعدة الأمان المركزية: **لا يجوز أن يحجب إعلان صفحة الدخول بلا مخرج** (انظر NO_DISMISS_PATH).
 */
object AdValidator {
    enum class Issue {
        PLACEMENT_NOT_ALLOWED, CONTENT_EMPTY, FIELD_TOO_LONG, TOO_MANY_MESSAGES, BAD_IMAGE_URL,
        /** لون ليس بصيغة #RRGGBB. */
        BAD_COLOR,
        /** رقم تصميم خارج نطاقه المسموح. */
        STYLE_RANGE,
        TOO_MANY_ACTIONS, BAD_ACTION_ID, DUPLICATE_ACTION_ID, ACTION_LABEL_EMPTY, ACTION_URL_INVALID, ACTION_PHONE_INVALID,
        LEARN_MORE_EMPTY, ACTION_RANGE,
        /** نافذة حاجبة بلا أي مخرج للزائر (لا زر × ولا إجراء إغلاق/إخفاء ولا إغلاق تلقائي ولا نقر خارجها). */
        NO_DISMISS_PATH,
        BEHAVIOR_RANGE,
        /** «النقر على الإعلان» مفعّل بلا أي إجراء انتقال. */
        CLICKABLE_WITHOUT_LINK,
        RULES_RANGE, SCHEDULE_INVALID,
        /** الـ Block الناتج أكبر من الحد المقبول على الراوتر (غالباً صورة data: كبيرة). */
        TOO_LARGE
    }

    private val URL_RE = Regex("^https?://[^\\s\"'<>]{1,500}$", RegexOption.IGNORE_CASE)
    private val IMG_DATA_RE = Regex("^data:image/(png|jpeg|gif|webp);base64,[A-Za-z0-9+/=]+$")
    private val ACTION_ID_RE = Regex("^[A-Za-z0-9_-]{1,12}$")
    private val PHONE_RE = Regex("^\\+?[0-9]{5,15}$")
    val COLOR_RE = Regex("^#[0-9A-Fa-f]{6}$")

    fun isColor(s: String?): Boolean = s != null && COLOR_RE.matches(s)
    fun isUrl(s: String?): Boolean = s != null && URL_RE.matches(s)
    fun isPhone(s: String?): Boolean = s != null && PHONE_RE.matches(s)
    fun isImage(s: String?): Boolean = s != null && (URL_RE.matches(s) || IMG_DATA_RE.matches(s))

    fun validate(spec: AdSpec): List<Issue> {
        val out = linkedSetOf<Issue>()
        val k = spec.kind
        if (spec.placement !in k.placements) out += Issue.PLACEMENT_NOT_ALLOWED
        content(spec, out)
        appearance(spec.appearance, out)
        actions(spec, out)
        behavior(spec, out)
        rules(spec.rules, out)
        // آخر فحص: حجم الناتج الفعلي (لا يُحسب إلا والباقي صالح لأن المولّد يفترض مدخلات صالحة)
        if (out.isEmpty() && AdRenderer.render("PREVIEW", spec).length > AdBlockCodec.MAX_BODY_CHARS) out += Issue.TOO_LARGE
        return out.toList()
    }

    private fun content(spec: AdSpec, out: MutableSet<Issue>) {
        val c = spec.content
        val img = c.imageUrl?.trim().orEmpty()
        if (img.isNotEmpty() && !isImage(img)) out += Issue.BAD_IMAGE_URL
        if (c.title.length > AdLimits.MAX_TITLE || c.text.length > AdLimits.MAX_TEXT || c.details.length > AdLimits.MAX_DETAILS) out += Issue.FIELD_TOO_LONG
        if (spec.kind == AdKind.TICKER) {
            val msgs = c.messages.filter { it.isNotBlank() }
            if (msgs.isEmpty()) out += Issue.CONTENT_EMPTY
            if (c.messages.size > AdLimits.MAX_MESSAGES) out += Issue.TOO_MANY_MESSAGES
            if (c.messages.any { it.length > AdLimits.MAX_MESSAGE }) out += Issue.FIELD_TOO_LONG
        } else {
            val empty = when (spec.kind) {
                AdKind.ALERT -> c.title.isBlank() && c.text.isBlank()
                else -> c.title.isBlank() && c.text.isBlank() && img.isEmpty()   // صورة وحدها إعلان صالح
            }
            if (empty) out += Issue.CONTENT_EMPTY
        }
    }

    private fun appearance(a: AdAppearance, out: MutableSet<Issue>) {
        val colors = listOf(a.backgroundColor, a.titleColor, a.textColor, a.borderColor, a.overlayColor, a.buttonColor, a.buttonTextColor)
        if (!(colors.all(::isColor) && (a.gradientTo == null || isColor(a.gradientTo)))) out += Issue.BAD_COLOR
        if (a.backgroundOpacity !in AdLimits.BACKGROUND_OPACITY || a.gradientAngle !in AdLimits.GRADIENT_ANGLE ||
            a.overlayOpacity !in AdLimits.OVERLAY_OPACITY || a.borderWidth !in AdLimits.BORDER_WIDTH ||
            a.borderRadius !in AdLimits.RADIUS || a.titleSize !in AdLimits.TITLE_SIZE || a.textSize !in AdLimits.TEXT_SIZE ||
            a.maxWidth !in AdLimits.MAX_WIDTH || a.padding !in AdLimits.PADDING || a.buttonRadius !in AdLimits.RADIUS ||
            a.barHeight !in AdLimits.BAR_HEIGHT
        ) out += Issue.STYLE_RANGE
    }

    private fun actions(spec: AdSpec, out: MutableSet<Issue>) {
        val list = spec.actions
        if (list.size > AdLimits.MAX_ACTIONS) out += Issue.TOO_MANY_ACTIONS
        if (list.map { it.id }.toSet().size != list.size) out += Issue.DUPLICATE_ACTION_ID
        for (a in list) {
            if (!ACTION_ID_RE.matches(a.id)) out += Issue.BAD_ACTION_ID
            val label = a.label.trim()
            // الشريط المتحرك لا يعرض أزرار نصية: الرابط يلتف حول النص والإغلاق زر ×
            if (spec.kind != AdKind.TICKER && label.isEmpty()) out += Issue.ACTION_LABEL_EMPTY
            if (label.length > AdLimits.MAX_LABEL) out += Issue.FIELD_TOO_LONG
            if (a.revealAfterSeconds !in AdLimits.ACTION_REVEAL) out += Issue.ACTION_RANGE
            when (a.type) {
                AdActionType.CLOSE -> Unit
                AdActionType.HIDE -> if (a.hideMinutes !in AdLimits.HIDE_MINUTES) out += Issue.ACTION_RANGE
                AdActionType.LINK -> if (!isUrl(a.url?.trim())) out += Issue.ACTION_URL_INVALID
                AdActionType.LEARN_MORE -> {
                    val u = a.url?.trim().orEmpty()
                    if (u.isNotEmpty()) { if (!isUrl(u)) out += Issue.ACTION_URL_INVALID }
                    else if (spec.content.details.isBlank()) out += Issue.LEARN_MORE_EMPTY
                }
                AdActionType.CALL -> if (!isPhone(a.phone?.trim())) out += Issue.ACTION_PHONE_INVALID
                AdActionType.WHATSAPP -> {
                    if (!isPhone(a.phone?.trim())) out += Issue.ACTION_PHONE_INVALID
                    if ((a.message?.length ?: 0) > AdLimits.MAX_MESSAGE) out += Issue.FIELD_TOO_LONG
                }
            }
        }
    }

    /** هل للزائر طريقة مضمونة للتخلص من هذا الإعلان؟ */
    fun hasDismissPath(spec: AdSpec): Boolean {
        val b = spec.behavior
        return b.closeButton != CloseButton.HIDDEN ||
            spec.actions.any { it.isDismissal } ||
            b.autoCloseSeconds in 1..AdLimits.AUTO_CLOSE.last ||
            (b.closeOnBackdrop && spec.placement != AdPlacement.FULLSCREEN && spec.kind == AdKind.POPUP)
    }

    private fun behavior(spec: AdSpec, out: MutableSet<Issue>) {
        val b = spec.behavior
        if (b.showDelaySeconds !in AdLimits.SHOW_DELAY || b.autoCloseSeconds !in AdLimits.AUTO_CLOSE ||
            b.animationMs !in AdLimits.ANIM_MS || b.marquee.loops !in AdLimits.TICKER_LOOPS ||
            (b.closeButton == CloseButton.DELAYED && b.closeRevealSeconds !in AdLimits.CLOSE_REVEAL)
        ) out += Issue.BEHAVIOR_RANGE
        if (spec.kind.blocking && !hasDismissPath(spec)) out += Issue.NO_DISMISS_PATH
        if (b.clickableBody && spec.actions.none { it.isNavigation }) out += Issue.CLICKABLE_WITHOUT_LINK
    }

    private fun rules(r: AdDisplayRules, out: MutableSet<Issue>) {
        if (r.frequency == AdFrequency.INTERVAL && r.intervalMinutes !in AdLimits.INTERVAL_MIN) out += Issue.RULES_RANGE
        if (r.maxTotalViews !in AdLimits.MAX_TOTAL_VIEWS || r.priority !in AdLimits.PRIORITY || r.resetToken !in AdLimits.RESET_TOKEN) out += Issue.RULES_RANGE
        if (r.reappear.trigger != ReappearTrigger.NONE &&
            (r.reappear.afterSeconds !in AdLimits.REAPPEAR_SECONDS || r.reappear.maxTimes !in AdLimits.REAPPEAR_TIMES)
        ) out += Issue.RULES_RANGE
        val s = r.schedule
        val sStart = s.startAtMs
        val sEnd = s.endAtMs
        if ((sStart != null && sStart < 0) || (sEnd != null && sEnd < 0) || (sStart != null && sEnd != null && sEnd <= sStart) ||
            s.daysMask !in 1..AdSchedule.ALL_DAYS || s.fromMinute !in AdLimits.TIME_OF_DAY || s.toMinute !in AdLimits.TIME_OF_DAY ||
            s.fromMinute == s.toMinute
        ) out += Issue.SCHEDULE_INVALID
    }
}

/**
 * تنبيهات لا تمنع النشر لكنها تنبّه لمشاكل شائعة: ضعف التباين، واستعمال نطاقات خارجية
 * (صفحة الدخول يراها من لم يسجّل بعد، فصورة/رابط خارجي لا يعمل قبل الدخول إلا إن سُمح بنطاقه في Walled Garden)،
 * وشريط لا يمكن إخفاؤه، وجدول يعتمد ساعة جهاز الزائر.
 */
object AdAdvisor {
    enum class Where { TITLE, TEXT, BUTTON, TICKER }

    sealed interface Warning {
        /** [ratio] نسبة التباين (WCAG)؛ الأقل من 3 صعبة القراءة. المحسوبة على اللون الصلب لا الشفافية (خلفية الصفحة غير معلومة). */
        data class LowContrast(val where: Where, val ratio: Double) : Warning
        data class ExternalHosts(val hosts: List<String>) : Warning
        /** إعلان غير حاجب بلا أي طريقة لإخفائه: سيبقى فوق الصفحة. */
        object NotDismissible : Warning
        /** الجدول الزمني يُقرأ من ساعة جهاز الزائر وقد تكون خاطئة. */
        object UsesDeviceClock : Warning
        /** إغلاق تلقائي أقصر من أن يُقرأ النص. */
        object ShortAutoClose : Warning
        /** بيانات نموذجية من القالب (صورة/رابط/هاتف تجريبي) ما زالت في الإعلان. */
        object PlaceholderContent : Warning
    }

    const val MIN_RATIO = 3.0
    private val HOST_RE = Regex("^https?://([^/:?#\\s]+)", RegexOption.IGNORE_CASE)

    private fun lum(hex: String): Double {
        fun ch(i: Int): Double {
            val v = hex.substring(1 + i * 2, 3 + i * 2).toInt(16) / 255.0
            return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch(0) + 0.7152 * ch(1) + 0.0722 * ch(2)
    }

    /** نسبة التباين بين لونين #RRGGBB (1..21). */
    fun contrast(fg: String, bg: String): Double {
        val a = lum(fg); val b = lum(bg)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    /** أسوأ تباين على لوني التدرج (إن وُجد). */
    private fun worst(fg: String, bg: String, bg2: String?): Double = minOf(contrast(fg, bg), bg2?.let { contrast(fg, it) } ?: Double.MAX_VALUE)

    fun externalHosts(spec: AdSpec): List<String> {
        val urls = (listOf(spec.content.imageUrl) + spec.actions.map { it.url }).filterNotNull().map { it.trim() }
        return urls.mapNotNull { HOST_RE.find(it)?.groupValues?.get(1)?.lowercase() }.distinct()
    }

    fun warnings(spec: AdSpec): List<Warning> {
        if (AdValidator.validate(spec).isNotEmpty()) return emptyList()
        val out = mutableListOf<Warning>()
        val a = spec.appearance
        val c = spec.content
        if (spec.kind == AdKind.TICKER) {
            worst(a.textColor, a.backgroundColor, a.gradientTo).let { if (it < MIN_RATIO) out += Warning.LowContrast(Where.TICKER, it) }
        } else {
            if (c.title.isNotBlank()) worst(a.titleColor, a.backgroundColor, a.gradientTo).let { if (it < MIN_RATIO) out += Warning.LowContrast(Where.TITLE, it) }
            if (c.text.isNotBlank()) worst(a.textColor, a.backgroundColor, a.gradientTo).let { if (it < MIN_RATIO) out += Warning.LowContrast(Where.TEXT, it) }
            if (spec.actions.any { it.look == AdActionLook.PRIMARY }) contrast(a.buttonTextColor, a.buttonColor).let { if (it < MIN_RATIO) out += Warning.LowContrast(Where.BUTTON, it) }
        }
        val hosts = externalHosts(spec)
        if (hosts.isNotEmpty()) out += Warning.ExternalHosts(hosts)
        if (!spec.kind.blocking && !AdValidator.hasDismissPath(spec) && spec.behavior.marquee.loops == 0) out += Warning.NotDismissible
        if (!spec.rules.schedule.isUnrestricted) out += Warning.UsesDeviceClock
        if (spec.kind != AdKind.TICKER && spec.behavior.autoCloseSeconds in 1..4) out += Warning.ShortAutoClose
        if (AdSamples.isPlaceholder(spec)) out += Warning.PlaceholderContent
        return out
    }
}
