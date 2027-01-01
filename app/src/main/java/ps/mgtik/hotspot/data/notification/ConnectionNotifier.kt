package ps.mgtik.hotspot.data.notification

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject
import javax.inject.Singleton

/**
 * مدير تشغيل الإشعار الدائم لحالة الاتصال (3.4). صار يُدير [ConnectionMonitorService] (خدمة Foreground، النوع specialUse)
 * بدل نشر الإشعار أثناء ظهور التطبيق فقط: بالخيار الصريح في الإعدادات يستمر الإشعار والمراقبة في الخلفية، ويُزال عند
 * إلغاء الخيار أو تسجيل الخروج من الراوتر أو وضع عدم الاتصال أو عدم الإعداد (قرار [ConnectionNotificationPlanner]).
 *
 * قيد Android 12+: لا تُبدأ خدمة مقدمة من الخلفية؛ لذلك تُبدأ والتطبيق ظاهر، وتبقى بعدها عاملة في الخلفية.
 * إن أُقلعت العملية في الخلفية (عامل WorkManager مثلاً) تنتظر الخدمة أول ظهور للتطبيق.
 */
@Singleton
class ConnectionNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val routerState: IRouterStateManager,
    private val prefs: AppPreferences
) {
    private val visible = MutableStateFlow(false)

    /** يُستدعى من الخيط الرئيسي (Application.onCreate) لأن تسجيل مراقب ProcessLifecycleOwner يتطلبه. */
    fun start(scope: CoroutineScope) {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { visible.value = true }
            override fun onStop(owner: LifecycleOwner) { visible.value = false }
        })
        // الخدمة تبقى بعد ذهاب التطبيق للخلفية، فالمخطط يُسأل بـ appVisible = true دائماً (الظهور شرط البدء فقط)
        combine(routerState.status, prefs.connectionNotification, visible) { status, enabled, appVisible ->
            ConnectionNotificationPlanner.plan(enabled, appVisible = true, status = status) to appVisible
        }
            .distinctUntilChanged()
            .onEach { (plan, appVisible) -> apply(plan, appVisible) }
            .launchIn(scope)
    }

    private fun apply(plan: ConnectionNotificationPlan, appVisible: Boolean) {
        if (ConnectionMonitorService.exitRequested) return
        when (plan) {
            ConnectionNotificationPlan.Keep -> Unit
            ConnectionNotificationPlan.None -> if (ConnectionMonitorService.running) ConnectionMonitorService.stop(context)
            else -> if (!ConnectionMonitorService.running && appVisible) {
                try {
                    ConnectionMonitorService.start(context)
                } catch (e: Exception) {
                    // منع النظام بدء خدمة المقدمة (تقييد الخلفية/الإذن): تُعاد المحاولة عند أول ظهور تالٍ للتطبيق
                }
            }
        }
    }
}
