package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/**
 * التمرير الذكي: الرأس (إحصائيات/تبويبات/بحث/فلاتر) يتحرك مع المحتوى عند التمرير للأسفل حتى يختفي،
 * ويعود فور أي تمرير للأعلى، وكاملاً عند الوصول لأول القائمة. لا إعادة تركيب أثناء الحركة:
 * الإزاحة تُقرأ داخل graphicsLayer فقط، والقائمة تحتفظ بحشوة علوية ثابتة بارتفاع الرأس.
 */
@Stable
class CollapsingHeaderState {
    var heightPx by mutableFloatStateOf(0f)
    /** 0 = ظاهر كاملاً، وكلما نقص (سالب) اختفى أكثر حتى -heightPx. */
    var offsetPx by mutableFloatStateOf(0f)

    val collapsedFraction: Float
        get() = if (heightPx <= 0f) 0f else (-offsetPx / heightPx).coerceIn(0f, 1f)

    fun expand() { offsetPx = 0f }
}

@Composable
fun rememberCollapsingHeaderState(): CollapsingHeaderState = remember { CollapsingHeaderState() }

/**
 * @param header محتوى الرأس القابل للتقلص (يوضع فوق القائمة).
 * @param content القائمة؛ تستلم ارتفاع الرأس لتضعه كـ contentPadding علوي.
 */
@Composable
fun MgtikCollapsingHeaderLayout(
    state: CollapsingHeaderState,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    header: @Composable ColumnScope.() -> Unit,
    content: @Composable (headerHeight: Dp) -> Unit
) {
    val density = LocalDensity.current
    val connection = remember(state, listState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (state.heightPx > 0f) {
                    state.offsetPx = (state.offsetPx + available.y).coerceIn(-state.heightPx, 0f)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) state.expand()
                return Offset.Zero
            }
        }
    }
    // أول القائمة أو قائمة لا تتمرر (بعد تصفية مثلاً): الرأس كاملاً دائماً
    LaunchedEffect(state, listState) {
        snapshotFlow {
            (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) ||
                (!listState.canScrollForward && !listState.canScrollBackward)
        }.collect { if (it) state.expand() }
    }

    Box(modifier.nestedScroll(connection)) {
        content(with(density) { state.heightPx.toDp() })
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { state.heightPx = it.height.toFloat() }
                .graphicsLayer {
                    translationY = state.offsetPx
                    alpha = 1f - 0.5f * state.collapsedFraction
                }
                .background(MaterialTheme.colorScheme.background),
            content = header
        )
    }
}
