package ps.mgtik.hotspot.ops.core

import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * معرّف ارتباط فعلي يسافر في سياق الكوروتين: كل طلب (راوتر/سحابة) ينفَّذ تحته يحمل نفس المعرّف في حدثه،
 * فيُربط الأمر بطلباته بالمعرّف لا بتقارب الوقت.
 *
 * [reportsOwnFailures]: الطبقة المستدعية (مثل Terminal) تسجّل فشل عمليتها بنفسها؛ فتُسجَّل طلبات النقل تحتها بنفس المعرّف
 * لكن لا كأخطاء مستقلة، حتى لا يُعدّ الفشل الواحد مرتين في المشكلات والمؤشرات.
 */
class OpsCorrelation(val id: String, val module: String? = null, val reportsOwnFailures: Boolean = false) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<OpsCorrelation> {
        fun newId(): String = UUID.randomUUID().toString()
    }
}

/**
 * نقطة وصول ثابتة للمسجّل من أماكن لا يصلها Hilt بسهولة (دوال مساعدة عامة مثل safeApiCall). تُضبط مرة عند إقلاع التطبيق.
 * قبل الضبط أو عند أي فشل: لا شيء يحدث (التسجيل لا يكسر العمل أبداً).
 */
object OpsTelemetry {
    @Volatile var recorder: OpsRecorder? = null

    fun record(e: OpsEvent) { try { recorder?.record(e) } catch (_: Throwable) { } }
}
