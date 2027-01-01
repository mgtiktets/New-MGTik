package ps.mgtik.hotspot.data.userman

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** حكم فحص قدرة على راوتر حقيقي. [INCONCLUSIVE] = لم تكفِ البيانات للحكم (لا يُعامل نجاحاً). */
enum class ProbeVerdict { PASS, FAIL, INCONCLUSIVE }

/** ترتيب صفوف جلسات المستخدم كما يعيدها الراوتر (بدون أي ترتيب من التطبيق). */
enum class SessionOrder { ASCENDING, DESCENDING, UNORDERED, UNKNOWN }

/**
 * ما ثبت فعلاً على هذا الراوتر (نتيجة فحص حقيقي، لا افتراض). كل ميزة تعتمد على قدرة غير موثقة تُفعَّل فقط حين تكون هنا PASS،
 * وتعود لسلوكها الآمن السابق (القراءة الكاملة المرشَّحة بالمستخدم) في غير ذلك. نفس مبدأ [LiveFilterGate] لكن بإثبات صريح محفوظ.
 */
data class UmCapabilities(
    /** عدّادات صف المستخدم (uptime/download/upload-used) تطابق مجموع جلساته. */
    val counters: ProbeVerdict = ProbeVerdict.INCONCLUSIVE,
    /** استعلام `?>حقل-البدء=قيمة` على الجلسات يعيد الجلسات اللاحقة فقط (بصيغة الراوتر وبصيغة التطبيق). */
    val timeFilter: ProbeVerdict = ProbeVerdict.INCONCLUSIVE,
    /** اسم حقل بدء الجلسة الذي نجح به فحص [timeFilter] (from-time/started). */
    val timeFilterKey: String? = null,
    val order: SessionOrder = SessionOrder.UNKNOWN,
    val probedAtMs: Long = 0L
) {
    val countersTrusted: Boolean get() = counters == ProbeVerdict.PASS
    val timeFilterTrusted: Boolean get() = timeFilter == ProbeVerdict.PASS && !timeFilterKey.isNullOrBlank()

    fun encode(): String =
        "counters=$counters;time=$timeFilter;key=${timeFilterKey.orEmpty()};order=$order;at=$probedAtMs"

    companion object {
        /** نص غير مفهوم أو ناقص = لا إثبات (القيم الافتراضية). */
        fun decode(raw: String?): UmCapabilities {
            if (raw.isNullOrBlank()) return UmCapabilities()
            val m = raw.split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it) to p.substring(it + 1) } }.toMap()
            fun <E : Enum<E>> parse(v: String?, all: Array<E>, default: E): E = all.firstOrNull { it.name == v } ?: default
            return UmCapabilities(
                counters = parse(m["counters"], ProbeVerdict.values(), ProbeVerdict.INCONCLUSIVE),
                timeFilter = parse(m["time"], ProbeVerdict.values(), ProbeVerdict.INCONCLUSIVE),
                timeFilterKey = m["key"]?.takeIf { it.isNotBlank() },
                order = parse(m["order"], SessionOrder.values(), SessionOrder.UNKNOWN),
                probedAtMs = m["at"]?.toLongOrNull() ?: 0L
            )
        }
    }
}

/**
 * UmCapabilityStore - حكم الفحوص لكل راوتر (مفتاح الراوتر = مضيف:منفذ:مستخدم). يُحفظ على الجهاز فيبقى بعد إعادة التشغيل،
 * وينتهي بعد [MAX_AGE_MS] (الراوتر قد يُحدَّث) فتعود الميزات المشروطة للسلوك الآمن حتى يُعاد الفحص.
 * لا أسرار ولا بيانات مستخدمين هنا: أحكام وأسماء حقول فقط.
 */
@Singleton
class UmCapabilityStore internal constructor(private val prefs: SharedPreferences?) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))
    /** للاختبارات: ذاكرة فقط. */
    constructor() : this(null as SharedPreferences?)

    private val memory = ConcurrentHashMap<String, UmCapabilities>()

    fun get(routerKey: String, nowMs: Long = System.currentTimeMillis()): UmCapabilities {
        val c = memory.getOrPut(routerKey) { UmCapabilities.decode(prefs?.getString(PREFIX + routerKey, null)) }
        return if (c.probedAtMs > 0L && nowMs - c.probedAtMs in 0..MAX_AGE_MS) c else UmCapabilities()
    }

    fun put(routerKey: String, caps: UmCapabilities) {
        memory[routerKey] = caps
        prefs?.edit()?.putString(PREFIX + routerKey, caps.encode())?.apply()
    }

    fun clear(routerKey: String) {
        memory.remove(routerKey)
        prefs?.edit()?.remove(PREFIX + routerKey)?.apply()
    }

    companion object {
        const val FILE = "um_capabilities"
        private const val PREFIX = "caps:"
        const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
    }
}

/** ما قرأه الفحص الخام من الراوتر (لا أحكام): الجلسات بترتيب الراوتر، عدّادات الصف، ونتيجة استعلامي المقارنة الزمنية. */
data class UmSessionProbeRaw(
    val sessions: List<UmSession>,
    val rowStats: UmUserRowStats?,
    val startKey: String?,
    val pivotRaw: String?,
    val pivotEpoch: Long?,
    /** عدد صفوف استعلام `?>key=<نص الراوتر نفسه>`؛ null = رفضه الراوتر. */
    val rawFilterCount: Int?,
    /** عدد صفوف استعلام `?>key=<صيغة التطبيق>`؛ null = رفضه الراوتر. يثبت صحة [UmUnits.formatRouterDateTime]. */
    val formattedFilterCount: Int?,
    /** عدد جلسات المستخدم التي بدأت بعد المحور حسب حساب التطبيق نفسه. */
    val expectedAfterPivot: Int
)

data class UmProbeReport(
    val username: String,
    val sessionCount: Int,
    val counters: ProbeVerdict,
    val countersDetail: String,
    val timeFilter: ProbeVerdict,
    val timeFilterDetail: String,
    val order: SessionOrder,
    val startKey: String?
) {
    fun toCapabilities(nowMs: Long) = UmCapabilities(
        counters = counters, timeFilter = timeFilter,
        timeFilterKey = startKey.takeIf { timeFilter == ProbeVerdict.PASS },
        order = order, probedAtMs = nowMs
    )
}

/** أحكام الفحوص: دوال نقية قابلة للاختبار بلا راوتر. */
object UmProbeJudge {
    private const val UPTIME_TOLERANCE_S = 60L
    private const val BYTES_TOLERANCE = 1L shl 20
    private const val RELATIVE_TOLERANCE = 0.01

    private fun close(a: Long, b: Long, abs: Long): Boolean =
        kotlin.math.abs(a - b) <= maxOf(abs, (maxOf(a, b) * RELATIVE_TOLERANCE).toLong())

    /** عدّادات الصف مقابل مجموع جلساته (بعد إزالة التكرار). بلا جلسات أو بلا عدّادات = غير قاطع. */
    fun counters(row: UmUserRowStats?, sessions: List<UmSession>): Pair<ProbeVerdict, String> {
        val rowUp = row?.uptimeSeconds; val rowDown = row?.downloadBytes; val rowUl = row?.uploadBytes
        if (row == null || rowUp == null || rowDown == null || rowUl == null) return ProbeVerdict.INCONCLUSIVE to "row counters unavailable"
        val rows = UmSessionHistory.dedupe(sessions)
        val sumUp = rows.sumOf { it.uptimeSeconds ?: 0L }
        val sumDown = rows.sumOf { it.downloadBytes }
        val sumUl = rows.sumOf { it.uploadBytes }
        val detail = "row up=$rowUp down=$rowDown ul=$rowUl; sessions(${rows.size}) up=$sumUp down=$sumDown ul=$sumUl"
        if (rows.isEmpty() || (sumUp == 0L && sumDown == 0L && sumUl == 0L)) return ProbeVerdict.INCONCLUSIVE to detail
        val ok = close(rowUp, sumUp, UPTIME_TOLERANCE_S) && close(rowDown, sumDown, BYTES_TOLERANCE) && close(rowUl, sumUl, BYTES_TOLERANCE)
        return (if (ok) ProbeVerdict.PASS else ProbeVerdict.FAIL) to detail
    }

    /** ترتيب أوقات البدء كما وصلت (بلا فرز). أقل من 3 أوقات مختلفة = غير معروف. */
    fun order(startEpochsInRouterOrder: List<Long>): SessionOrder {
        val v = startEpochsInRouterOrder
        if (v.size < 3 || v.distinct().size < 2) return SessionOrder.UNKNOWN
        val pairs = v.zipWithNext()
        return when {
            pairs.all { (a, b) -> a <= b } -> SessionOrder.ASCENDING
            pairs.all { (a, b) -> a >= b } -> SessionOrder.DESCENDING
            else -> SessionOrder.UNORDERED
        }
    }

    /**
     * الاستعلام الزمني صالح فقط إن طابق العددان (بنص الراوتر وبصيغة التطبيق) ما حسبه التطبيق، وكان الفحص مميِّزاً
     * (المتوقع أكبر من صفر وأقل من الكل، وإلا فنتيجة فارغة/كاملة قد تأتي من تصفية خاطئة أيضاً).
     */
    fun timeFilter(total: Int, expected: Int, rawCount: Int?, formattedCount: Int?, startKey: String?): Pair<ProbeVerdict, String> {
        val detail = "total=$total expected=$expected router(raw)=${rawCount ?: "rejected"} router(formatted)=${formattedCount ?: "rejected"} key=${startKey.orEmpty()}"
        if (startKey == null) return ProbeVerdict.INCONCLUSIVE to detail
        if (rawCount == null || formattedCount == null) return ProbeVerdict.FAIL to detail
        if (total < 3 || expected <= 0 || expected >= total) return ProbeVerdict.INCONCLUSIVE to detail
        return (if (rawCount == expected && formattedCount == expected) ProbeVerdict.PASS else ProbeVerdict.FAIL) to detail
    }

    fun report(username: String, raw: UmSessionProbeRaw): UmProbeReport {
        val (c, cd) = counters(raw.rowStats, raw.sessions)
        val deduped = UmSessionHistory.dedupe(raw.sessions)
        val (t, td) = timeFilter(deduped.size, raw.expectedAfterPivot, raw.rawFilterCount, raw.formattedFilterCount, raw.startKey)
        val order = order(raw.sessions.mapNotNull { UmUnits.parseRouterDateTime(it.startedRaw) })
        return UmProbeReport(username, raw.sessions.size, c, cd, t, td, order, raw.startKey)
    }
}
