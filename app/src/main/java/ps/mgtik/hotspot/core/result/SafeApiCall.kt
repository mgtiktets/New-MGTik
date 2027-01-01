package ps.mgtik.hotspot.core.result

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * مغلف استدعاءات الـ API والعمليات السحابية
 * يمنع تسرب Exceptions النقل والشبكة إلى طبقة Presentation
 */
suspend inline fun <T> safeApiCall(
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    crossinline apiCall: suspend () -> T
): AppResult<T> {
    return withContext(dispatcher) {
        try {
            AppResult.Success(apiCall())
        } catch (e: CancellationException) {
            throw e // إلغاء الكوروتين (مثل إيقاف Worker) لا يُحوَّل إلى خطأ عمل
        } catch (e: Exception) {
            val error = ApiError.mapThrowable(e)
            // مركز العمليات: إخفاقات Firebase فقط (لا يفعل شيئاً لغيرها ولا يرمي)
            ps.mgtik.hotspot.ops.monitor.CloudCallMapper.reportFailure(e, error, kotlin.coroutines.coroutineContext[ps.mgtik.hotspot.ops.core.OpsCorrelation.Key])
            AppResult.Error(error)
        }
    }
}
