package ps.mgtik.hotspot.domain.model

/** حكم مبدئي على ضبط ساعة الراوتر (استدلال فقط، لا يغيّر أي إعداد على الراوتر). */
enum class RouterClockHealth {
    /** السنة معقولة، والفرق عن الهاتف (إن أمكنت المقارنة) ضمن الحد. */
    OK,
    /** فرق ملحوظ عن وقت الهاتف بعد احتساب المنطقة الزمنية للراوتر. */
    DRIFT,
    /** السنة أقدم من الحد المعقول (غالباً ساعة لم تُضبط بعد إعادة التشغيل/تفريغ البطارية). */
    NOT_SET
}

/**
 * قراءة واحدة لـ `/system/clock` من الراوتر نفسه.
 *
 * [wallSeconds] = وقت الجدار على الراوتر (التاريخ والساعة كما تُعرض عليه) بالثواني على محور موحّد يُعامل كأنه UTC؛ لا يُقارن
 * بوقت الهاتف مباشرة، ويُستعمل للعرض فقط عبر تنسيقه بمنطقة UTC. التقدّم بين قراءتين يُحسب من مؤقّت الجهاز الرتيب لا من ساعة الهاتف.
 */
data class RouterClockReading(
    val wallSeconds: Long,
    /** اسم المنطقة الزمنية على الراوتر (مثل Asia/Jerusalem أو manual)؛ null إن لم يُعرض. */
    val timeZoneName: String?,
    /** فرق التوقيت عن UTC بالثواني (gmt-offset)؛ null إن لم يوفّره الإصدار. */
    val gmtOffsetSeconds: Int?,
    val health: RouterClockHealth,
    /** فرق وقت الراوتر (UTC) عن وقت الهاتف (UTC) لحظة القراءة بالثواني؛ null إن تعذّرت المقارنة. للحكم فقط لا للعرض كوقت. */
    val driftSeconds: Long?,
    /**
     * true = الراوتر لم يعرض gmt-offset (RouterOS 6 بمنطقة manual غالباً) فاعتُبر وقته الجداري بتوقيت منطقة الهاتف عند حساب [driftSeconds].
     * افتراض معلن لا حقيقة مقاسة؛ تأكيد الضبط يمر عبر حوار يعرض الوقتين.
     */
    val offsetAssumed: Boolean = false
) {
    /** السنة كما يعرضها الراوتر. */
    val year: Int get() = java.time.LocalDateTime.ofEpochSecond(wallSeconds, 0, java.time.ZoneOffset.UTC).year

    companion object {
        /** أي سنة أقدم تُعدّ ساعة غير مضبوطة (RouterOS بلا ضبط يبدأ من 1970). */
        const val MIN_PLAUSIBLE_YEAR = 2024
        /** فرق أكبر من خمس دقائق عن الهاتف يُعلَّم. */
        const val DRIFT_THRESHOLD_SECONDS = 300L
    }
}


/** نتيجة ضبط ساعة الراوتر من الهاتف: القراءتان قبل/بعد، والفرق المتبقي المقاس فعلاً بقراءة تحقق مستقلة. */
data class ClockSyncResult(
    val before: RouterClockReading,
    val after: RouterClockReading,
    /** الفرق المتبقي (راوتر − هاتف) بالثواني بعد الضبط؛ null إن تعذّر القياس. */
    val residualSeconds: Long?,
    /** true = أُعيد الضبط مرة ثانية لأن القياس الأول تجاوز السماح. */
    val retried: Boolean,
    /** عميل NTP على الراوتر مفعّل (قد يعيد تعديل الوقت بنفسه)؛ null = تعذّرت القراءة (حزمة ntp غير مثبتة مثلاً). */
    val ntpEnabled: Boolean?
) {
    val isPrecise: Boolean get() = residualSeconds != null && kotlin.math.abs(residualSeconds) <= ClockSyncPlan.TOLERANCE_SECONDS
}

/** صيغة التاريخ التي يعرضها الراوتر نفسه؛ نكتب بها لا بصيغة نفترضها (v6: jan/02/2026، v7: 2026-01-02). */
enum class RouterDateStyle { ROS_MONTH_NAME, ISO }

/** حساب الهدف الزمني للضبط: دوال نقية قابلة للاختبار بلا شبكة. */
object ClockSyncPlan {
    /** سماح التحقق: الراوتر يخزن ثواني صحيحة والهاتف يقرّب، فخطأ ثانيتين ضمن الدقة الممكنة. */
    const val TOLERANCE_SECONDS = 2L
    /** سقف زمن الذهاب المفترض؛ أعلى منه القياس غير موثوق فلا يُعتمد في التعويض. */
    const val MAX_ONE_WAY_MS = 1_500L

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun detectStyle(rawDate: String?): RouterDateStyle =
        if (rawDate?.trim()?.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$")) == true) RouterDateStyle.ISO else RouterDateStyle.ROS_MONTH_NAME

    /** ثانية الهدف (UTC) التي يجب أن يعرضها الراوتر لحظة وصول الأمر إليه: أول حدّ ثانية قادم بعد احتساب زمن الذهاب. */
    fun targetEpochSecond(phoneNowMs: Long, oneWayMs: Long): Long = (phoneNowMs + oneWayMs) / 1000 + 1

    /** مهلة الانتظار قبل الإرسال ليصل الأمر عند حدّ الثانية تماماً؛ دائماً في (0, 1000]. */
    fun waitBeforeSendMs(phoneNowMs: Long, oneWayMs: Long): Long = targetEpochSecond(phoneNowMs, oneWayMs) * 1000 - oneWayMs - phoneNowMs

    /** الوقت الجداري على الراوتر = الهدف UTC + فرق منطقة الراوتر. */
    fun wallFor(targetEpochSecond: Long, offsetSeconds: Int): Long = targetEpochSecond + offsetSeconds

    fun formatDate(wallSeconds: Long, style: RouterDateStyle): String {
        val t = java.time.LocalDateTime.ofEpochSecond(wallSeconds, 0, java.time.ZoneOffset.UTC)
        return when (style) {
            RouterDateStyle.ISO -> String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", t.year, t.monthValue, t.dayOfMonth)
            RouterDateStyle.ROS_MONTH_NAME -> String.format(java.util.Locale.ROOT, "%s/%02d/%04d", months[t.monthValue - 1], t.dayOfMonth, t.year)
        }
    }

    fun formatTime(wallSeconds: Long): String {
        val t = java.time.LocalDateTime.ofEpochSecond(wallSeconds, 0, java.time.ZoneOffset.UTC)
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", t.hour, t.minute, t.second)
    }
}
