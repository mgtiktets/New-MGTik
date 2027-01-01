package ps.mgtik.hotspot.domain.advertising

/*
 * نموذج الإعلان الديناميكي - أربع طبقات منفصلة تماماً، لا تعرف إحداها تفاصيل الأخرى:
 *
 *   1) القالب  (AdKind + AdPlacement + AdAppearance)   : كيف يبدو الإعلان وأين يقع.
 *   2) المحتوى (AdContent)                              : ماذا يقول (نصوص/صورة/أيقونة).
 *   3) الإجراءات والسلوك (AdAction + AdBehavior)        : ماذا يفعل الزائر وماذا يفعل الإعلان بنفسه (إغلاق/إخفاء/رابط/مدة/حركة).
 *   4) شروط العرض (AdDisplayRules)                      : متى ولمن وكم مرة ومتى يعود.
 *
 * [AdSpec] تجمع الطبقات الأربع لإعلان واحد. [AdTemplate] = AdSpec بمحتوى نموذجي + اسم (مدمج أو من المستخدم).
 * الإعلان يأخذ «نسخة» من القالب عند الإنشاء (copy-on-create): تعديل قالب لا يغيّر إعلاناً منشوراً على الراوتر بصمت.
 */

/** الحالة الفعلية لتركيب الإعلان على الراوتر (تُشتق من قراءة الصفحة، لا من السجل المحلي وحده). */
enum class AdInstallStatus { NOT_INSTALLED, INSTALLED, UPDATED, MODIFIED_EXTERNALLY, MISSING, DISABLED, ERROR }

/** حدود القيم في مكان واحد: المدقّق والمولّد وواجهة الإعداد كلها تقرأ منها (لا أرقام سحرية مكررة). */
object AdLimits {
    val SHOW_DELAY = 0..120
    val AUTO_CLOSE = 0..600
    val CLOSE_REVEAL = 1..30
    val ACTION_REVEAL = 0..60
    val ANIM_MS = 100..1000
    val TICKER_LOOPS = 0..20
    val INTERVAL_MIN = 1..43_200
    val MAX_TOTAL_VIEWS = 0..1000
    val REAPPEAR_SECONDS = 30..86_400
    val REAPPEAR_TIMES = 1..20
    val HIDE_MINUTES = 0..525_600
    val PRIORITY = 0..9
    val RESET_TOKEN = 1..9_999
    val TIME_OF_DAY = 0..1440
    val BACKGROUND_OPACITY = 0..100
    val GRADIENT_ANGLE = 0..360
    val OVERLAY_OPACITY = 0..90
    val BORDER_WIDTH = 0..8
    val RADIUS = 0..40
    val TITLE_SIZE = 12..48
    val TEXT_SIZE = 10..32
    val MAX_WIDTH = 240..720
    val PADDING = 8..48
    val BAR_HEIGHT = 24..96
    const val MAX_ACTIONS = 4
    const val MAX_MESSAGES = 6
    const val MAX_TITLE = 120
    const val MAX_TEXT = 1000
    const val MAX_DETAILS = 2000
    const val MAX_MESSAGE = 300
    const val MAX_LABEL = 40
    const val MAX_NAME = 60
    const val MAX_URL = 500
}

/** نوع الإعلان = عائلة القوالب. POPUP نافذة حاجبة (مودال)، والبقية لا تحجب الصفحة. */
enum class AdKind {
    /** نافذة منبثقة فوق طبقة معتمة. */
    POPUP,
    /** شريط نص متحرك (أو ثابت بتبديل رسائل). */
    TICKER,
    /** تنبيه/إشعار صغير غير حاجب (Toast) بنبرة: معلومة، نجاح، تحذير، خطر. */
    ALERT,
    /** إعلان ثابت: لافتة بصورة، بطاقة عائمة أو بطاقة داخل الصفحة. */
    STATIC;

    val blocking: Boolean get() = this == POPUP

    /** المواضع المسموحة لكل نوع. */
    val placements: List<AdPlacement>
        get() = when (this) {
            POPUP -> listOf(AdPlacement.CENTER, AdPlacement.TOP, AdPlacement.BOTTOM, AdPlacement.FULLSCREEN)
            TICKER -> listOf(AdPlacement.TOP, AdPlacement.BOTTOM)
            ALERT -> listOf(AdPlacement.TOP, AdPlacement.BOTTOM, AdPlacement.TOP_LEFT, AdPlacement.TOP_RIGHT, AdPlacement.BOTTOM_LEFT, AdPlacement.BOTTOM_RIGHT)
            STATIC -> listOf(AdPlacement.TOP, AdPlacement.BOTTOM, AdPlacement.BOTTOM_LEFT, AdPlacement.BOTTOM_RIGHT, AdPlacement.INLINE)
        }

    val defaultPlacement: AdPlacement
        get() = when (this) { POPUP -> AdPlacement.CENTER; TICKER -> AdPlacement.TOP; ALERT -> AdPlacement.TOP_RIGHT; STATIC -> AdPlacement.BOTTOM }
}

/** الموضع: يسار/يمين فيزيائيان (لا start/end) لأن اتجاه صفحة Login غير معروف. */
enum class AdPlacement { CENTER, TOP, BOTTOM, FULLSCREEN, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, INLINE }

enum class AdAnim { NONE, FADE, SLIDE, ZOOM }

enum class AdIcon(val entity: String) {
    NONE(""), INFO("&#8505;&#65039;"), SUCCESS("&#9989;"), WARNING("&#9888;&#65039;"), DANGER("&#9940;"),
    MEGAPHONE("&#128226;"), GIFT("&#127873;"), WIFI("&#128246;")
}

enum class AdFont(val css: String) {
    TAHOMA("Tahoma,Arial,sans-serif"),
    ARIAL("Arial,Helvetica,sans-serif"),
    SYSTEM("system-ui,-apple-system,'Segoe UI',Roboto,sans-serif"),
    SERIF("Georgia,'Times New Roman',serif"),
    MONO("'Courier New',monospace")
}

enum class AdAlign(val css: String) { START("start"), CENTER("center"), END("end") }

/** اتجاه حركة الشريط: RIGHT_TO_LEFT = يتحرك من اليمين إلى اليسار. */
enum class TickerDirection { RIGHT_TO_LEFT, LEFT_TO_RIGHT }

enum class TickerSpeed(val secondsPerPass: Int) { SLOW(28), NORMAL(16), FAST(9) }

// ───────────────────────── 1) المظهر (جزء القالب) ─────────────────────────

/**
 * مظهر موحّد لكل الأنواع. الألوان «#RRGGBB» فقط والأرقام ضمن [AdLimits]، فلا يدخل نص حر إلى CSS.
 * [barHeight] للشريط المتحرك واللافتات الثابتة؛ [textSize]/[titleBold] هما خط الشريط أيضاً.
 */
data class AdAppearance(
    val backgroundColor: String = "#FFFFFF",
    /** لون ثانٍ يحوّل الخلفية إلى تدرج؛ null = لون واحد. */
    val gradientTo: String? = null,
    val gradientAngle: Int = 135,
    /** شفافية الخلفية 0..100 (100 = معتمة). */
    val backgroundOpacity: Int = 100,
    val titleColor: String = "#222222",
    val textColor: String = "#222222",
    val borderColor: String = "#CCCCCC",
    val borderWidth: Int = 0,
    val borderRadius: Int = 12,
    val fontFamily: AdFont = AdFont.TAHOMA,
    val titleSize: Int = 20,
    val textSize: Int = 15,
    val titleBold: Boolean = true,
    val align: AdAlign = AdAlign.CENTER,
    val maxWidth: Int = 420,
    val padding: Int = 20,
    val shadow: Boolean = true,
    val overlayColor: String = "#000000",
    val overlayOpacity: Int = 55,
    val buttonColor: String = "#1565C0",
    val buttonTextColor: String = "#FFFFFF",
    val buttonRadius: Int = 8,
    val barHeight: Int = 36
)

// ───────────────────────── 2) المحتوى ─────────────────────────

/**
 * ما يقوله الإعلان. [messages] لرسائل الشريط (واحدة أو أكثر)، و[details] نص «معرفة المزيد» المنبسط داخل الإعلان.
 * الحقول غير المستعملة في النوع تُتجاهل عند التوليد (مثلاً الشريط لا يعرض title).
 */
data class AdContent(
    val title: String = "",
    val text: String = "",
    val imageUrl: String? = null,
    val icon: AdIcon = AdIcon.NONE,
    val details: String = "",
    val messages: List<String> = emptyList()
)

// ───────────────────────── 3) الإجراءات والسلوك ─────────────────────────

/**
 * الإجراءات الجاهزة (لا أكواد يدوية):
 *  CLOSE = إغلاق (يعود وفق قواعد العرض)، HIDE = إخفاء مدة معينة أو حتى إعادة التعيين،
 *  LINK = انتقال إلى رابط، LEARN_MORE = رابط أو لوحة تفاصيل داخلية، CALL = اتصال هاتفي، WHATSAPP = محادثة واتساب.
 */
enum class AdActionType { CLOSE, HIDE, LINK, LEARN_MORE, CALL, WHATSAPP }

enum class AdActionLook { PRIMARY, SECONDARY, LINK }

/**
 * إجراء واحد. [id] ثابت داخل الإعلان. [label] نص الزر.
 * [hideMinutes] لـ HIDE (0 = حتى تغيير رمز إعادة التعيين). [closeAfter] إغلاق الإعلان بعد تنفيذ إجراء الرابط.
 * [revealAfterSeconds] يخفي الزر حتى تمر المدة (مثلاً زر «تخطي» بعد 5 ثوانٍ).
 */
data class AdAction(
    val id: String,
    val type: AdActionType,
    val label: String,
    val look: AdActionLook = AdActionLook.PRIMARY,
    val url: String? = null,
    val phone: String? = null,
    val message: String? = null,
    val hideMinutes: Int = 0,
    val closeAfter: Boolean = false,
    val newTab: Boolean = true,
    val revealAfterSeconds: Int = 0
) {
    /** هل الإجراء يصل إلى وجهة خارجية (رابط/اتصال/واتساب)؟ */
    val isNavigation: Boolean
        get() = type == AdActionType.LINK || type == AdActionType.CALL || type == AdActionType.WHATSAPP ||
            (type == AdActionType.LEARN_MORE && !url.isNullOrBlank())

    val isDismissal: Boolean get() = type == AdActionType.CLOSE || type == AdActionType.HIDE
}

enum class CloseButton {
    /** زر × ظاهر من البداية. */
    SHOW,
    /** زر × يظهر بعد [AdBehavior.closeRevealSeconds] (عدّاد داخل الزر). */
    DELAYED,
    /** بلا زر ×؛ الإغلاق عبر الإجراءات أو المدة فقط. */
    HIDDEN
}

/** حركة الشريط المتحرك. [loops] = عدد المرات قبل أن يخفي الشريط نفسه (0 = بلا نهاية). */
data class AdMarquee(
    val animated: Boolean = true,
    val direction: TickerDirection = TickerDirection.RIGHT_TO_LEFT,
    val speed: TickerSpeed = TickerSpeed.NORMAL,
    val loops: Int = 0,
    val pauseButton: Boolean = true
)

/** سلوك الإعلان نفسه (مستقل عن محتواه وعن شروط ظهوره). */
data class AdBehavior(
    val showDelaySeconds: Int = 1,
    /** 0 = لا إغلاق تلقائي. */
    val autoCloseSeconds: Int = 0,
    /** شريط تقدم وعدّاد للثواني المتبقية قبل الإغلاق التلقائي. */
    val showCountdown: Boolean = false,
    /** إيقاف العدّ التنازلي أثناء تمرير المؤشر فوق الإعلان. */
    val pauseOnHover: Boolean = true,
    val closeButton: CloseButton = CloseButton.SHOW,
    val closeRevealSeconds: Int = 5,
    val closeOnBackdrop: Boolean = true,
    val closeOnEscape: Boolean = true,
    val enter: AdAnim = AdAnim.FADE,
    val exit: AdAnim = AdAnim.FADE,
    val animationMs: Int = 300,
    /** النقر على أي مكان في الإعلان ينفّذ أول إجراء انتقال (لافتات الصور). */
    val clickableBody: Boolean = false,
    val marquee: AdMarquee = AdMarquee()
)

// ───────────────────────── 4) شروط العرض ─────────────────────────

/** EVERY_VISIT = عند كل تحميل للصفحة، PER_SESSION = مرة لكل جلسة متصفح، INTERVAL = مرة كل [AdDisplayRules.intervalMinutes]. */
enum class AdFrequency { EVERY_VISIT, PER_SESSION, INTERVAL }

enum class ReappearTrigger {
    NONE,
    /** يعود بعد [AdReappear.afterSeconds] من إغلاقه. */
    TIMER,
    /** يعود حين لا يتفاعل الزائر مع الصفحة مدة [AdReappear.afterSeconds] بعد إغلاقه. */
    IDLE
}

/** إعادة الظهور داخل الزيارة نفسها بعد الإغلاق (لا تعمل بعد إجراء الإخفاء). لا تُحتسب مشاهدة جديدة. */
data class AdReappear(
    val trigger: ReappearTrigger = ReappearTrigger.NONE,
    val afterSeconds: Int = 300,
    val maxTimes: Int = 3
)

/**
 * جدول زمني بتوقيت جهاز الزائر. [daysMask]: بت 0 = الأحد ... بت 6 = السبت (ترتيب JavaScript getDay).
 * نافذة اليوم [fromMinute, toMinute) بالدقائق؛ إن كانت from > to فهي تعبر منتصف الليل.
 */
data class AdSchedule(
    val startAtMs: Long? = null,
    val endAtMs: Long? = null,
    val daysMask: Int = ALL_DAYS,
    val fromMinute: Int = 0,
    val toMinute: Int = 1440
) {
    val isUnrestricted: Boolean get() = startAtMs == null && endAtMs == null && daysMask == ALL_DAYS && fromMinute == 0 && toMinute == 1440

    companion object { const val ALL_DAYS = 127 }
}

enum class AdAudience { ALL, MOBILE, DESKTOP }

/**
 * متى يظهر الإعلان ولمن. العدّادات تُحفظ في متصفح الزائر (localStorage) لا على الراوتر.
 * [resetToken]: رفعه يعيد تعيين عدّادات وإخفاء كل الزوار لهذا الإعلان. [priority] الأصغر أولاً حين تتزاحم نوافذ.
 */
data class AdDisplayRules(
    val frequency: AdFrequency = AdFrequency.PER_SESSION,
    val intervalMinutes: Int = 1440,
    /** حد أقصى لمرات العرض لكل جهاز (0 = بلا حد). */
    val maxTotalViews: Int = 0,
    val reappear: AdReappear = AdReappear(),
    val schedule: AdSchedule = AdSchedule(),
    val audience: AdAudience = AdAudience.ALL,
    val priority: Int = 5,
    val resetToken: Int = 1
)

// ───────────────────────── الإعلان الكامل والقالب والسجل ─────────────────────────

data class AdSpec(
    val templateId: String? = null,
    val kind: AdKind,
    val placement: AdPlacement = kind.defaultPlacement,
    val content: AdContent = AdContent(),
    val appearance: AdAppearance = AdAppearance(),
    val actions: List<AdAction> = emptyList(),
    val behavior: AdBehavior = AdBehavior(),
    val rules: AdDisplayRules = AdDisplayRules()
) {
    /** يطبّق قالباً على هذا الإعلان مع الاحتفاظ بمحتواه (إن كان فارغاً للحقل يؤخذ نموذج القالب). */
    fun withTemplate(t: AdTemplate): AdSpec {
        val s = t.spec
        val keepsContent = content.takeIf { it.hasAnyText || it.imageUrl != null } ?: s.content
        return s.copy(templateId = t.id, content = keepsContent)
    }
}

val AdContent.hasAnyText: Boolean
    get() = title.isNotBlank() || text.isNotBlank() || messages.any { it.isNotBlank() }

/** قالب: بنية + مظهر + إجراءات افتراضية + سلوك + قواعد، ومحتوى نموذجي للمعاينة. [nameKey] للمدمج (تترجمه الواجهة)، [name] لقوالب المستخدم. */
data class AdTemplate(
    val id: String,
    val builtIn: Boolean,
    val name: String,
    val nameKey: String?,
    val spec: AdSpec,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    /** إعلان جديد من هذا القالب. */
    fun instantiate(): AdSpec = spec.copy(templateId = id)
}

/**
 * السجل المحلي للإعلان. [installedHash] = بصمة آخر محتوى كُتب فعلاً وتم التحقق منه على الراوتر،
 * و[hostHash] = بصمة الصفحة المضيفة بدون Block. [revision] يزيد عند كل كتابة ناجحة (1 = التركيب الأول).
 */
data class AdRecord(
    val id: String,
    val routerId: String,
    val name: String,
    val spec: AdSpec,
    val enabled: Boolean,
    val installedHash: String?,
    val hostHash: String?,
    val revision: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val installedAt: Long?
)
