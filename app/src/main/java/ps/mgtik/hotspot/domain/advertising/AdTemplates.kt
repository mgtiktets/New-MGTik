package ps.mgtik.hotspot.domain.advertising

/**
 * سمات ألوان جاهزة: تغيّر الألوان والحدود وشكل الأزرار فقط، ولا تمسّ الأحجام والمحتوى والسلوك.
 * (تحلّ محل AdPreset القديم الذي كان يستبدل كل المظهر.)
 */
enum class AdTheme(val appearance: AdAppearance) {
    CLASSIC(AdAppearance()),
    DARK(AdAppearance(backgroundColor = "#1E1E2E", titleColor = "#FFFFFF", textColor = "#E0E0E0", borderColor = "#44475A", borderWidth = 1,
        buttonColor = "#BB86FC", buttonTextColor = "#000000")),
    ALERT(AdAppearance(backgroundColor = "#FFF3E0", titleColor = "#E65100", textColor = "#3E2723", borderColor = "#E65100", borderWidth = 3,
        buttonColor = "#E65100", buttonTextColor = "#FFFFFF")),
    OFFER(AdAppearance(backgroundColor = "#E8F5E9", gradientTo = "#C8E6C9", titleColor = "#1B5E20", textColor = "#1B5E20", borderRadius = 20,
        buttonColor = "#2E7D32", buttonTextColor = "#FFFFFF", buttonRadius = 24)),
    GLASS(AdAppearance(backgroundColor = "#FFFFFF", backgroundOpacity = 85, overlayOpacity = 35, borderColor = "#FFFFFF", borderWidth = 1,
        borderRadius = 24, buttonColor = "#0277BD", buttonTextColor = "#FFFFFF", buttonRadius = 20)),
    NEWS(AdAppearance(backgroundColor = "#0D47A1", gradientTo = "#1565C0", titleColor = "#FFFFFF", textColor = "#FFFFFF",
        buttonColor = "#FFC107", buttonTextColor = "#212121")),
    DANGER(AdAppearance(backgroundColor = "#B71C1C", titleColor = "#FFFFFF", textColor = "#FFFFFF", buttonColor = "#FFFFFF", buttonTextColor = "#B71C1C"));

    /** يطبّق ألوان السمة على مظهر قائم ويُبقي الأحجام والخطوط والمحاذاة كما هي. */
    fun applyTo(a: AdAppearance): AdAppearance = appearance.let { t ->
        a.copy(
            backgroundColor = t.backgroundColor, gradientTo = t.gradientTo, backgroundOpacity = t.backgroundOpacity,
            titleColor = t.titleColor, textColor = t.textColor, borderColor = t.borderColor, borderWidth = t.borderWidth,
            borderRadius = t.borderRadius, overlayOpacity = t.overlayOpacity, buttonColor = t.buttonColor,
            buttonTextColor = t.buttonTextColor, buttonRadius = t.buttonRadius
        )
    }
}

/** نصوص نموذجية للقوالب المدمجة (يختار المستدعي اللغة)؛ المجال لا يعرف موارد أندرويد. */
data class TemplateTexts(
    val offerTitle: String, val offerText: String, val offerButton: String,
    val noticeTitle: String, val noticeText: String, val ok: String,
    val moreLabel: String, val moreDetails: String, val hideToday: String,
    val news: String, val news2: String, val alertTitle: String, val alertText: String,
    val whatsapp: String, val call: String, val skip: String
) {
    companion object {
        val AR = TemplateTexts(
            "عرض خاص لمشتركينا", "اشترك الآن في باقة الشهر واحصل على خصم خاص لفترة محدودة.", "اطلب الآن",
            "تنبيه هام", "ستتم صيانة الشبكة الليلة من الساعة 12 حتى 2 صباحاً.", "حسناً",
            "معرفة المزيد", "تفاصيل العرض: يسري على الباقات الشهرية فقط، ولا يجمع مع عروض أخرى.", "لا تُظهر اليوم",
            "مرحباً بكم في شبكتنا — للاستفسار تواصلوا معنا", "عروض جديدة على الباقات هذا الأسبوع", "إشعار", "تم تحديث أسعار الباقات.",
            "تواصل عبر واتساب", "اتصل بنا", "تخطّي"
        )
        val EN = TemplateTexts(
            "Special offer for our subscribers", "Subscribe to the monthly package now and get a limited-time discount.", "Order now",
            "Important notice", "The network will be down for maintenance tonight from 12 to 2 AM.", "OK",
            "Learn more", "Offer details: monthly packages only, cannot be combined with other offers.", "Don't show today",
            "Welcome to our network — contact us for any inquiries", "New package offers this week", "Notice", "Package prices have been updated.",
            "Chat on WhatsApp", "Call us", "Skip"
        )
    }
}

/** بيانات نموذجية لا تُنشر كما هي: يحذّر [AdAdvisor] إن بقيت في الإعلان. */
object AdSamples {
    const val URL = "https://example.com"
    const val PHONE = "+0000000000"
    const val IMAGE = "data:image/png;base64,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"

    fun isPlaceholder(spec: AdSpec): Boolean =
        spec.content.imageUrl == IMAGE ||
            spec.actions.any { it.url?.trim()?.startsWith(URL) == true || it.phone?.trim() == PHONE }
}

/**
 * القوالب المدمجة. كل قالب = نوع + موضع + مظهر + إجراءات افتراضية + سلوك + قواعد عرض مناسبة لنوعه؛
 * والمستخدم يعدّل كل شيء بعد الإنشاء. المعرّفات ثابتة ("builtin.<key>") وتبقى صالحة لسجلات الإعلانات.
 */
object AdTemplates {
    const val PREFIX = "builtin."

    fun builtIn(t: TemplateTexts = TemplateTexts.AR): List<AdTemplate> = listOf(
        // ── نوافذ منبثقة ──
        tpl("popup_offer", AdKind.POPUP, AdPlacement.CENTER,
            AdContent(title = t.offerTitle, text = t.offerText),
            AdTheme.OFFER.applyTo(AdAppearance()),
            listOf(link("a1", t.offerButton, closeAfter = true)),
            AdBehavior(enter = AdAnim.ZOOM)),
        tpl("popup_notice", AdKind.POPUP, AdPlacement.CENTER,
            AdContent(title = t.noticeTitle, text = t.noticeText, icon = AdIcon.WARNING),
            AdTheme.ALERT.applyTo(AdAppearance()),
            listOf(AdAction("a1", AdActionType.CLOSE, t.ok)),
            AdBehavior(closeButton = CloseButton.HIDDEN),
            AdDisplayRules(frequency = AdFrequency.EVERY_VISIT)),
        tpl("popup_image", AdKind.POPUP, AdPlacement.CENTER,
            AdContent(imageUrl = AdSamples.IMAGE),
            AdAppearance(padding = 8, maxWidth = 480, backgroundColor = "#FFFFFF"),
            emptyList(),
            AdBehavior(enter = AdAnim.ZOOM)),
        tpl("popup_fullscreen", AdKind.POPUP, AdPlacement.FULLSCREEN,
            AdContent(title = t.offerTitle, text = t.offerText, icon = AdIcon.GIFT),
            AdTheme.DARK.applyTo(AdAppearance(titleSize = 30, textSize = 18)),
            listOf(link("a1", t.offerButton, closeAfter = true), AdAction("a2", AdActionType.CLOSE, t.skip, AdActionLook.LINK, revealAfterSeconds = 3)),
            AdBehavior(autoCloseSeconds = 15, showCountdown = true, closeButton = CloseButton.DELAYED, closeRevealSeconds = 3, closeOnBackdrop = false)),
        tpl("popup_sheet", AdKind.POPUP, AdPlacement.BOTTOM,
            AdContent(title = t.offerTitle, text = t.offerText, details = t.moreDetails),
            AdTheme.GLASS.applyTo(AdAppearance(maxWidth = 560)),
            listOf(
                AdAction("a1", AdActionType.LEARN_MORE, t.moreLabel, AdActionLook.PRIMARY),
                AdAction("a2", AdActionType.HIDE, t.hideToday, AdActionLook.LINK, hideMinutes = 1440)
            ),
            AdBehavior(enter = AdAnim.SLIDE, exit = AdAnim.SLIDE)),
        // ── أشرطة ──
        tpl("ticker_news", AdKind.TICKER, AdPlacement.TOP,
            AdContent(messages = listOf(t.news)),
            AdTheme.NEWS.applyTo(AdAppearance(barHeight = 38, textSize = 15, borderRadius = 0)),
            emptyList(),
            AdBehavior(showDelaySeconds = 0, enter = AdAnim.SLIDE, exit = AdAnim.SLIDE),
            AdDisplayRules(frequency = AdFrequency.EVERY_VISIT)),
        tpl("ticker_alert", AdKind.TICKER, AdPlacement.BOTTOM,
            AdContent(messages = listOf(t.noticeText)),
            AdTheme.DANGER.applyTo(AdAppearance(barHeight = 40, borderRadius = 0)),
            listOf(AdAction("a1", AdActionType.HIDE, t.hideToday, hideMinutes = 60)),
            AdBehavior(showDelaySeconds = 0, marquee = AdMarquee(speed = TickerSpeed.FAST)),
            AdDisplayRules(frequency = AdFrequency.EVERY_VISIT)),
        tpl("ticker_static", AdKind.TICKER, AdPlacement.TOP,
            AdContent(messages = listOf(t.news, t.news2)),
            AdTheme.DARK.applyTo(AdAppearance(barHeight = 40, borderRadius = 0)),
            emptyList(),
            AdBehavior(showDelaySeconds = 0, marquee = AdMarquee(animated = false)),
            AdDisplayRules(frequency = AdFrequency.EVERY_VISIT)),
        // ── تنبيهات ──
        tpl("alert_info", AdKind.ALERT, AdPlacement.TOP_RIGHT,
            AdContent(title = t.alertTitle, text = t.alertText, icon = AdIcon.INFO),
            AdAppearance(maxWidth = 360, padding = 14, titleSize = 16, textSize = 14, align = AdAlign.START),
            emptyList(),
            AdBehavior(autoCloseSeconds = 12, showCountdown = true, enter = AdAnim.SLIDE, exit = AdAnim.FADE)),
        tpl("alert_warning", AdKind.ALERT, AdPlacement.TOP,
            AdContent(title = t.noticeTitle, text = t.noticeText, icon = AdIcon.WARNING),
            AdTheme.ALERT.applyTo(AdAppearance(maxWidth = 560, padding = 14, titleSize = 16, textSize = 14, align = AdAlign.START)),
            listOf(AdAction("a1", AdActionType.CLOSE, t.ok, AdActionLook.SECONDARY)),
            AdBehavior(closeButton = CloseButton.HIDDEN, enter = AdAnim.SLIDE, exit = AdAnim.SLIDE),
            AdDisplayRules(frequency = AdFrequency.EVERY_VISIT)),
        tpl("alert_promo", AdKind.ALERT, AdPlacement.BOTTOM_RIGHT,
            AdContent(title = t.offerTitle, text = t.offerText, icon = AdIcon.GIFT),
            AdTheme.OFFER.applyTo(AdAppearance(maxWidth = 360, padding = 14, titleSize = 16, textSize = 14, align = AdAlign.START)),
            listOf(AdAction("a1", AdActionType.WHATSAPP, t.whatsapp, phone = AdSamples.PHONE, message = t.offerTitle, closeAfter = true)),
            AdBehavior(showDelaySeconds = 4, enter = AdAnim.SLIDE, exit = AdAnim.FADE),
            AdDisplayRules(reappear = AdReappear(ReappearTrigger.TIMER, 600, 2))),
        // ── إعلانات ثابتة ──
        tpl("static_banner", AdKind.STATIC, AdPlacement.BOTTOM,
            AdContent(imageUrl = AdSamples.IMAGE),
            AdAppearance(padding = 8, borderRadius = 0, shadow = true),
            listOf(link("a1", t.offerButton)),
            AdBehavior(showDelaySeconds = 0, clickableBody = true, enter = AdAnim.SLIDE, exit = AdAnim.SLIDE),
            AdDisplayRules(frequency = AdFrequency.EVERY_VISIT)),
        tpl("static_card", AdKind.STATIC, AdPlacement.INLINE,
            AdContent(title = t.offerTitle, text = t.offerText, imageUrl = AdSamples.IMAGE),
            AdAppearance(maxWidth = 420, align = AdAlign.START),
            listOf(AdAction("a1", AdActionType.CALL, t.call, phone = AdSamples.PHONE)),
            AdBehavior(showDelaySeconds = 0, closeButton = CloseButton.HIDDEN, enter = AdAnim.FADE, exit = AdAnim.NONE),
            AdDisplayRules(frequency = AdFrequency.EVERY_VISIT)),
        tpl("static_corner", AdKind.STATIC, AdPlacement.BOTTOM_LEFT,
            AdContent(title = t.offerTitle, text = t.offerText),
            AdTheme.CLASSIC.applyTo(AdAppearance(maxWidth = 320, padding = 14, titleSize = 16, textSize = 14, align = AdAlign.START)),
            listOf(AdAction("a1", AdActionType.WHATSAPP, t.whatsapp, phone = AdSamples.PHONE)),
            AdBehavior(showDelaySeconds = 3, enter = AdAnim.SLIDE, exit = AdAnim.FADE))
    )

    fun find(id: String, t: TemplateTexts = TemplateTexts.AR): AdTemplate? = builtIn(t).firstOrNull { it.id == id }

    private fun link(id: String, label: String, closeAfter: Boolean = false) =
        AdAction(id, AdActionType.LINK, label, AdActionLook.PRIMARY, url = AdSamples.URL, closeAfter = closeAfter)

    private fun tpl(
        key: String, kind: AdKind, placement: AdPlacement, content: AdContent, appearance: AdAppearance, actions: List<AdAction>,
        behavior: AdBehavior, rules: AdDisplayRules = AdDisplayRules()
    ): AdTemplate {
        val id = PREFIX + key
        return AdTemplate(id, true, "", key, AdSpec(id, kind, placement, content, appearance, actions, behavior, rules))
    }
}
