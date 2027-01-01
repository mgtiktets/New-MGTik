package ps.mgtik.hotspot.ui.designsystem

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween

/** رموز الحركة الموحّدة: هادئة وسريعة وخفيفة على البطارية. */
object MgtikMotion {
    const val Fast = 120
    const val Standard = 200
    const val Emphasized = 280

    fun <T> fast() = tween<T>(Fast, easing = FastOutSlowInEasing)
    fun <T> standard() = tween<T>(Standard, easing = FastOutSlowInEasing)
    fun <T> emphasized() = tween<T>(Emphasized, easing = FastOutSlowInEasing)
}
