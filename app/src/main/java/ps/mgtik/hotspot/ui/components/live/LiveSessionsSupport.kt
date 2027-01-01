package ps.mgtik.hotspot.ui.components.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.viewmodel.LiveDataSource
import ps.mgtik.hotspot.ui.viewmodel.LiveSessionsUiState
import ps.mgtik.hotspot.ui.viewmodel.LiveSessionsViewModel
import ps.mgtik.hotspot.ui.viewmodel.OverviewInsightsViewModel
import ps.mgtik.hotspot.ui.viewmodel.UserLiveSessionsViewModel
import ps.mgtik.hotspot.ui.util.formatTimeOfDay12

/**
 * يشغّل التحديث الدوري للجلسات الحية ما دامت الشاشة مرئية فقط (ON_START..ON_STOP): الخروج منها أو ذهاب التطبيق
 * للخلفية يوقف الدورة والطلب الجاري (توفير بطارية وبيانات). الاستحواذ معدود فتتشارك شاشتان المصدر نفسه بلا تعارض.
 */
@Composable
fun LiveSessionsPolling(viewModel: LiveSessionsViewModel) =
    LifecyclePolling(viewModel, acquire = viewModel::acquire, release = viewModel::release)

/** كالسابق لجلسة مستخدم واحد فقط ([UserLiveSessionsViewModel]): قراءات مرشَّحة على الراوتر بدل كل المتصلين. */
@Composable
fun UserLiveSessionsPolling(viewModel: UserLiveSessionsViewModel) =
    LifecyclePolling(viewModel, acquire = viewModel::acquire, release = viewModel::release)

/** مؤشرات Overview (ساعة الراوتر وعدد Logs): قراءات الراوتر ما دامت الشاشة مرئية فقط. */
@Composable
fun OverviewInsightsPolling(viewModel: OverviewInsightsViewModel) =
    LifecyclePolling(viewModel, acquire = viewModel::acquire, release = viewModel::release)

@Composable
private fun LifecyclePolling(key: Any, acquire: () -> Unit, release: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, key) {
        var held = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!held) { held = true; acquire() }
                Lifecycle.Event.ON_STOP -> if (held) { held = false; release() }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            if (held) release()
        }
    }
}

/** وقت اليوم بنظام 12 ساعة («09:05:07 م»). المدد (formatSessionDuration) تبقى hh:mm:ss لأنها مقدار زمن لا ساعة حائط. */
fun formatClock(millis: Long): String = formatTimeOfDay12(millis)

/** مدة جلسة للعرض: hh:mm:ss، ومع أيام «1d 02:03:04»؛ null = غير متاحة (لا صفر مضلل). */
fun formatSessionDuration(seconds: Long?): String {
    if (seconds == null) return "—"
    val d = seconds / 86_400
    val h = seconds % 86_400 / 3_600
    val m = seconds % 3_600 / 60
    val s = seconds % 60
    val clock = String.format(java.util.Locale.US, "%02d:%02d:%02d", h, m, s)
    return if (d > 0) "${d}d $clock" else clock
}

/**
 * نص حالة موثوقية البيانات لبطاقة/شاشة: مباشر + وقت، أو مخزنة + وقت آخر نجاح، أو سبب الفشل.
 * حين تكون جلسات Hotspot غير مقروءة الآن (والرقم الإجمالي لذلك جزئي) يُضاف ذلك صراحةً بدل عرض الرقم كأنه كامل.
 */
@Composable
fun liveStatusText(state: LiveSessionsUiState): String {
    val base = when {
        state.source == LiveDataSource.LIVE && state.lastSuccessAt != null ->
            stringResource(R.string.live_status_live_fmt, formatClock(state.lastSuccessAt))
        state.source == LiveDataSource.CACHED && state.lastSuccessAt != null ->
            stringResource(R.string.live_status_cached_fmt, formatClock(state.lastSuccessAt))
        state.errorResId != null ->
            stringResource(if (state.errorIsConnectivity) R.string.live_err_router else R.string.live_err_data)
        else -> stringResource(R.string.common_loading)
    }
    // الملاحظة تخص حالة المصدر الأول «مباشر» فقط؛ حين يكون User Manager نفسه مخزناً أو فاشلاً فالتحذير الأعمّ يكفي
    if (state.source != LiveDataSource.LIVE || !state.hotspotPartial) return base
    val note = state.hotspotLastSuccessAt
        ?.let { stringResource(R.string.live_status_hotspot_stale_fmt, formatClock(it)) }
        ?: stringResource(R.string.live_status_hotspot_missing)
    return "$base · $note"
}
