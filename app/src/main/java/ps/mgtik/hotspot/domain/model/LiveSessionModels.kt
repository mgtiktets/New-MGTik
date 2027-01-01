package ps.mgtik.hotspot.domain.model

/**
 * LiveSession - جلسة نشطة الآن كما يقرؤها التطبيق من User Manager على الراوتر (جلسات المحاسبة بحالة حيّة) عبر RouterConnectionManager.
 * مصدرها الراوتر وحده؛ لا تُستعمل للبيانات المالية أو دورة الاشتراك.
 *
 * اتجاه العدّادات من منظور المستخدم: upload = ما أرسله العميل، download = ما استقبله.
 * [profile] هو الباقة المُسندة للمستخدم في User Manager ويبقى null إن تعذّرت قراءتها (لا تخمين).
 * [uptimeSeconds] = ساعة الراوتر − وقت بداية الجلسة إن أمكن، وإلا uptime المبلَّغ؛ وعدّادات User Manager تتحدّث مع حزم المحاسبة المرحلية فقط.
 */
data class LiveSession(
    /** معرّف جلسة User Manager (.id)؛ يُحوَّل عند الفصل إلى مطابقة (مستخدم + MAC/عنوان) على NAS ولا يُستعمل مباشرة معه. */
    val sessionId: String,
    val username: String,
    val address: String,
    val macAddress: String,
    val profile: String?,
    val uptimeSeconds: Long?,
    val uploadBytes: Long,
    val downloadBytes: Long,
    /** نتيجة التحقق من وجود الجلسة على NAS (قراءة فقط): CONFIRMED مؤكدة، UNVERIFIED تعذّرت قراءة NAS (غير مؤكدة لا مرفوضة). */
    val confirmation: LiveConfirmation = LiveConfirmation.UNVERIFIED,
    /** NAS/الراوتر الذي سجّل الجلسة كما أبلغ User Manager؛ فارغ = غير متوفر. */
    val nasAddress: String = "",
    /** وقت بدء الجلسة كما أعاده الراوتر (بتوقيته)؛ null = غير متوفر. */
    val startedRaw: String? = null,
    /** لحظة بدء الجلسة الحقيقية (epoch UTC) من ساعة الراوتر؛ null = غير معروفة (لا تقدير). */
    val startedEpochSeconds: Long? = null
) {
    val totalBytes: Long get() = uploadBytes + downloadBytes
}

/** نتيجة فصل جلسة: [AlreadyGone] = لم تعد موجودة على الراوتر (انتهت قبل الأمر) وهي حالة متحققة لا خطأ. */
enum class DisconnectOutcome { DISCONNECTED, ALREADY_GONE }

enum class LiveConfirmation { CONFIRMED, UNVERIFIED }

/**
 * لقطة الجلسات الحية: [sessions] متصلون فعلاً (مؤكدون على NAS أو غير مُتحقَّق منهم لتعذّر قراءته)،
 * و[stale] جلسات يراها User Manager نشطة بينما NAS (قُرئ بنجاح) لا يعرفها: عالقة لا تُعرض كمتصلة ولا تُحذف سجلاتها.
 */
data class LiveSnapshot(
    val sessions: List<LiveSession>,
    val stale: List<LiveSession> = emptyList(),
    /**
     * جلسات Hotspot النشطة من القراءة الواحدة نفسها لـ `/ip/hotspot/active` التي تؤكد جلسات User Manager (لا قراءة ثانية في الدورة)؛
     * null = تعذّرت القراءة (الرقم جزئي: User Manager وحده) وسببها في [hotspotError].
     */
    val hotspot: List<ActiveSession>? = null,
    val hotspotError: ps.mgtik.hotspot.core.result.ApiError? = null
) {
    /** القائمة الموحّدة للمتصلين الآن: مصدر وحيد لعدد Overview وإشعار الخدمة الخلفية وشاشتي S30 وS15. */
    val active: List<ActiveSession> get() = ps.mgtik.hotspot.domain.usecase.ActiveSessionRules.merge(sessions, hotspot)
}

/** مصدر الجلسة النشطة: Hotspot محلي (`/ip/hotspot/active`) أو User Manager (جلسة محاسبة حيّة). */
enum class ActiveSessionKind { HOTSPOT, USER_MANAGER }

/**
 * جلسة نشطة موحّدة لقائمة «المتصلون الآن». لا مصدر بيانات جديد: تُشتق من [LiveSession] (User Manager) ومن جلسات Hotspot المقروءة
 * بـ HotspotSource. [um] هي الجلسة الأصلية لجلسات User Manager (للفصل) وnull لجلسات Hotspot.
 * اتجاه العدّادات كما في [LiveSession]: upload = ما أرسله العميل، download = ما استقبله.
 */
data class ActiveSession(
    /** مفتاح فريد عبر المصدرين (يحمل نوع المصدر) لاستعماله مفتاحاً للقائمة. */
    val key: String,
    val kind: ActiveSessionKind,
    /** معرّف الجلسة في مصدرها (.id)؛ لا يُقارن بين المصدرين. */
    val sourceId: String,
    val username: String,
    val address: String,
    val macAddress: String,
    val profile: String?,
    val uptimeSeconds: Long?,
    val startedEpochSeconds: Long?,
    val uploadBytes: Long,
    val downloadBytes: Long,
    /** Hotspot فقط: السيرفر وطريقة الدخول (فارغ = غير متوفر). */
    val server: String = "",
    val loginBy: String = "",
    val um: LiveSession? = null
) {
    val totalBytes: Long get() = uploadBytes + downloadBytes

    companion object {
        fun fromUserMan(s: LiveSession) = ActiveSession(
            key = "um:" + s.sessionId, kind = ActiveSessionKind.USER_MANAGER, sourceId = s.sessionId,
            username = s.username, address = s.address, macAddress = s.macAddress, profile = s.profile,
            uptimeSeconds = s.uptimeSeconds, startedEpochSeconds = s.startedEpochSeconds,
            uploadBytes = s.uploadBytes, downloadBytes = s.downloadBytes, um = s
        )
    }
}
