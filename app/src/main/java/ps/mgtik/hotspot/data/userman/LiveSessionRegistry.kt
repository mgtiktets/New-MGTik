package ps.mgtik.hotspot.data.userman

import ps.mgtik.hotspot.domain.model.LiveSession

/** جلسة في السجل: [firstSeenMs] أول قراءة رأى فيها التطبيق هذه الجلسة (لا يعني بدايتها الفعلية على الراوتر). */
data class RegistryEntry(val session: LiveSession, val firstSeenMs: Long, val lastSeenMs: Long)

/**
 * ملخص مشتق من السجل. [version] هو إصدار السجل الذي أُنتج منه، فلا تُعرض أرقام من إصدارين مختلفين معاً.
 * لا بيانات مالية هنا: عدّ وحجم استهلاك الجلسات الحية فقط.
 */
data class LiveSessionSummary(
    val version: Long = 0L,
    val sessionCount: Int = 0,
    val userCount: Int = 0,
    val totalBytes: Long = 0L,
    /** عدد الجلسات لكل باقة؛ الجلسات التي تعذّرت معرفة باقتها لا تُنسب لباقة (لا تخمين). */
    val sessionsByProfile: Map<String, Int> = emptyMap()
) {
    val profileNames: List<String> get() = sessionsByProfile.keys.sorted()
}

/** سجل المتصلين الآن في الذاكرة فقط، مفتاحه معرّف الجلسة ([LiveSession.sessionId]) لا اسم المستخدم (للمستخدم الواحد أكثر من جلسة). */
data class LiveRegistry(
    val entries: Map<String, RegistryEntry> = emptyMap(),
    val version: Long = 0L,
    val summary: LiveSessionSummary = LiveSessionSummary()
) {
    /** الجلسات بترتيب ثابت (اسم المستخدم ثم المعرّف) كي لا تقفز القائمة بين قراءتين متطابقتين. */
    val sessions: List<LiveSession> get() = entries.values.map { it.session }.sortedWith(compareBy({ it.username.lowercase() }, { it.sessionId }))
}

/**
 * تحديث السجل من قراءة ناجحة كاملة للجلسات الحية (دالة نقية، بلا شبكة).
 * قراءة ناجحة هي الحقيقة: ما غاب عنها يخرج من السجل (انتهت جلسته)، وما بقي يحتفظ بـ firstSeen.
 * [LiveRegistry.version] يزيد فقط إذا تغيّر شيء فعلاً، والملخص يُعاد حسابه عندها فقط (حساب تزايدي بسيط:
 * قراءة بلا تغيير لا تكلّف شيئاً ولا تُغيّر ما تعرضه الشاشات).
 * قراءة فاشلة لا تمرّ هنا أصلاً: السجل القديم يبقى كما هو ويُعلَّم قديماً من الطبقة التي تملك حالة المصدر.
 */
object LiveSessionRegistry {
    /**
     * أقصى مدة يُحتفظ فيها بسجل جلسات لم يُتحقق منه (كل محاولات الجلب فشلت منذ آخر نجاح). فشل مؤقت لا يمسح شيئاً (يبقى السجل
     * «مخزناً» بعلامة صريحة)، لكن بعد هذه المدة لا يمكن الادعاء أن الجلسات ما زالت قائمة: يُفرَّغ السجل وتُخفى الأرقام
     * (حالة «غير معروف» لا «صفر»). بيانات تشغيلية بالذاكرة فقط، فلا أثر على أي سجل دائم.
     */
    const val MAX_UNVERIFIED_MS = 10 * 60_000L

    /** هل مضى على آخر نجاح أطول من [maxMs] فلا يجوز الاستمرار في عرض السجل؟ (الفرق بين «انتهت» و«تعذّر التحقق» يبقى بالحالة CACHED قبلها). */
    fun isUnverifiableTooLong(lastSuccessMs: Long?, nowMs: Long, maxMs: Long = MAX_UNVERIFIED_MS): Boolean =
        lastSuccessMs != null && nowMs - lastSuccessMs > maxMs

    fun update(prev: LiveRegistry, fresh: List<LiveSession>, nowMs: Long): LiveRegistry {
        val next = LinkedHashMap<String, RegistryEntry>(fresh.size)
        for (s in fresh) {
            val old = prev.entries[s.sessionId]
            next[s.sessionId] = RegistryEntry(s, old?.firstSeenMs ?: nowMs, nowMs)
        }
        val changed = next.size != prev.entries.size ||
            next.any { (id, e) -> prev.entries[id]?.session != e.session }
        if (!changed) return prev.copy(entries = next)
        val version = prev.version + 1
        return LiveRegistry(next, version, summarize(next.values.map { it.session }, version))
    }

    fun summarize(sessions: List<LiveSession>, version: Long): LiveSessionSummary = LiveSessionSummary(
        version = version,
        sessionCount = sessions.size,
        userCount = sessions.map { it.username.lowercase() }.toSet().size,
        totalBytes = sessions.sumOf { it.totalBytes },
        sessionsByProfile = sessions.mapNotNull { it.profile }.groupingBy { it }.eachCount()
    )
}
