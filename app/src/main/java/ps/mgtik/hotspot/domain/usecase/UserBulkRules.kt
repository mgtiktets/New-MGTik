package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.LocalUserRecord
import ps.mgtik.hotspot.domain.model.SystemClass
import ps.mgtik.hotspot.domain.model.UserRecordStatus
import ps.mgtik.hotspot.domain.model.UserSyncStatus
import ps.mgtik.hotspot.domain.model.UserUsageSnapshot
import java.time.Instant

/**
 * سبب اعتبار مستخدم مسجَّل محلياً «مفقوداً عن الراوتر». كل سبب مبني على **مقارنة فعلية** بين سجلات التطبيق وقراءة ناجحة
 * لمستخدمي User Manager؛ تعذّر الاتصال أو فشل القراءة لا يُنتج أي سبب (لا يُعدّ المستخدم مفقوداً بالافتراض).
 */
enum class MissingReason {
    /** سجّلته المطابقة (reconcile) غائباً، وآخر قراءة ناجحة تؤكد غيابه. */
    REGISTRY_AND_READ,
    /** سجّلته المطابقة غائباً عن الراوتر (آخر مطابقة ناجحة). */
    REGISTRY,
    /** غائب عن آخر قراءة ناجحة لمستخدمي User Manager (أُخذت بعد آخر تعديل على سجله). */
    LAST_READ,
    /** لم يُنشأ على الراوتر بعد: مزامنة السجل معلّقة أو فاشلة (ليس حذفاً من الراوتر). */
    NOT_CREATED
}

object MissingFromRouterRules {

    /** «غائب فعلاً عن الراوتر» (يُعاد تصديره)؛ [MissingReason.NOT_CREATED] لم يُنشأ بعد ويُعالَج بإعادة المزامنة فلا يُعدّ غياباً. */
    fun isAbsent(reason: MissingReason?): Boolean = reason != null && reason != MissingReason.NOT_CREATED

    /** من [reasons] الغائبون فعلاً فقط (للفلتر وعدّاده)؛ يستثني «لم يُنشأ بعد». */
    fun absentOnly(reasons: Map<String, MissingReason>): Map<String, MissingReason> = reasons.filterValues { isAbsent(it) }

    /**
     * يعيد سبب الفقد لكل سجل مفقود فقط (غير المفقودين لا يظهرون في الخريطة).
     * - [registryMissing]: معرّفات السجلات التي أغلقت/فتحت المطابقة لها سجل MISSING مفتوحاً.
     * - [usage]: آخر لقطة **ناجحة** (null = لم تُقرأ أو فشلت ⇒ لا دليل منها). الغياب عنها دليل فقط إن كانت اللقطة أحدث
     *   من آخر تعديل على السجل، كي لا يُعدّ مستخدم أُنشئ/أُعيد تصديره قبل لحظة «مفقوداً» لأن اللقطة أقدم منه.
     */
    fun evaluate(
        users: List<LocalUserRecord>,
        registryMissing: Set<String>,
        usage: UserUsageSnapshot?
    ): Map<String, MissingReason> {
        val out = HashMap<String, MissingReason>()
        for (u in users) {
            val inRegistry = u.recordUuid in registryMissing
            val absentInRead = usage != null && !usage.states.containsKey(u.routerUsername.trim().lowercase()) &&
                usage.readAtMillis >= lastTouchedMs(u)
            val reason = when {
                inRegistry && absentInRead -> MissingReason.REGISTRY_AND_READ
                inRegistry -> MissingReason.REGISTRY
                u.syncStatus != UserSyncStatus.SYNCED && usage != null && absentInRead -> MissingReason.NOT_CREATED
                absentInRead -> MissingReason.LAST_READ
                else -> null
            }
            if (reason != null) out[u.recordUuid] = reason
        }
        return out
    }

    /** آخر لحظة لُمس فيها السجل (إنشاء/تعديل)؛ نص غير مقروء ⇒ Long.MAX_VALUE فلا نستند إلى لقطة لا نستطيع ترتيبها زمنياً. */
    internal fun lastTouchedMs(u: LocalUserRecord): Long {
        fun ms(s: String): Long? = s.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        val c = ms(u.createdAt)
        val m = ms(u.updatedAt)
        return listOfNotNull(c, m).maxOrNull() ?: Long.MAX_VALUE
    }
}

/** الإجراءات الجماعية المتاحة على مستخدمين NORMAL محدَّدين (المشتركون الشهريون عملياتهم من شاشة الاشتراك). */
enum class BulkUserAction { ENABLE, DISABLE, RENEW, RETRY_SYNC, REEXPORT, DELETE_FROM_ROUTER, ARCHIVE }

object BulkUserRules {

    /**
     * هل ينطبق [action] على [user] الآن؟ نفس شروط إجراءات البطاقة الفردية:
     *  - لا أمر معلّق على المستخدم، والمشترك الشهري مستثنى دائماً.
     *  - تفعيل/تعطيل/تجديد/حذف من الراوتر: الحساب موجود على الراوتر (لا سبب فقد).
     *  - إعادة التصدير: غائب عن الراوتر بعد أن كان مُنشأً؛ إعادة المزامنة: سجل غير SYNCED.
     *  - الأرشفة: مسموحة للغائب والموجود.
     */
    fun applies(action: BulkUserAction, user: LocalUserRecord, hasPending: Boolean, missing: MissingReason?): Boolean {
        if (hasPending || user.systemClass != SystemClass.NORMAL) return false
        val onRouter = missing == null
        return when (action) {
            BulkUserAction.ENABLE -> onRouter && user.status == UserRecordStatus.DISABLED
            BulkUserAction.DISABLE -> onRouter && user.status != UserRecordStatus.DISABLED
            BulkUserAction.RENEW -> onRouter
            BulkUserAction.DELETE_FROM_ROUTER -> onRouter
            BulkUserAction.REEXPORT -> missing != null && missing != MissingReason.NOT_CREATED
            BulkUserAction.RETRY_SYNC -> user.syncStatus != UserSyncStatus.SYNCED
            BulkUserAction.ARCHIVE -> true
        }
    }

    /** المنطبق عليهم الإجراء من المحدَّدين (بترتيب القائمة). */
    fun eligible(
        action: BulkUserAction, selected: List<LocalUserRecord>,
        pending: (LocalUserRecord) -> Boolean, missing: (LocalUserRecord) -> MissingReason?
    ): List<LocalUserRecord> = selected.filter { applies(action, it, pending(it), missing(it)) }
}
