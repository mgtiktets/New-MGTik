package ps.mgtik.hotspot.ui.components.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/**
 * تحديث دوري مرتبط بدورة الحياة: ينفّذ [action] فور بدء الشاشة ثم كل [intervalMs]، ويتوقف تماماً عند ذهابها للخلفية
 * (لا استعلامات راوتر بلا مشاهد) ويستأنف بقراءة فورية عند العودة. [enabled] = false (مثلاً الراوتر غير متصل) يوقف الحلقة
 * بلا قراءات فاشلة متراكمة؛ عودته إلى true تعيد القراءة فوراً.
 */
@Composable
fun PollWhileStarted(intervalMs: Long, enabled: Boolean = true, action: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val current = rememberUpdatedState(action)
    LaunchedEffect(owner, enabled, intervalMs) {
        if (!enabled) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                current.value()
                delay(intervalMs)
            }
        }
    }
}
