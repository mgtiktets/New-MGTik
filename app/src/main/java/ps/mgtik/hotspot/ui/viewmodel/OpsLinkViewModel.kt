package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import ps.mgtik.hotspot.ops.core.OpsLink
import ps.mgtik.hotspot.ops.core.OpsNavigator
import javax.inject.Inject

/** يكشف وجهة الربط المعلّقة لشاشة مركز العمليات كي تبدّل التبويب؛ الاستهلاك يتولاه التبويب المعني. [open] لمن يطلق الانتقال (مؤشرات «الآن»). */
@HiltViewModel
class OpsLinkViewModel @Inject constructor(private val navigator: OpsNavigator) : ViewModel() {
    val pending: StateFlow<OpsLink?> = navigator.pending
    fun open(link: OpsLink) = navigator.open(link)
    fun consume(link: OpsLink) = navigator.consume(link)
}
