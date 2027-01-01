package ps.mgtik.hotspot.data.broadband

import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SubscriptionStatus

/** ما يحدث لأمر في مركز البرودباند على حساب يملكه اشتراك: لا تجديد ولا تاريخ خارج محرك الاشتراك. */
sealed interface LinkedRoute {
    /** لا علاقة له بالمدة أو الفوترة: يُنفذ على الراوتر كالمعتاد. */
    data object Router : LinkedRoute
    data object Renew : LinkedRoute
    data object Suspend : LinkedRoute
    data object Resume : LinkedRoute
    /** الاشتراك نشط والحساب معطّل: يُعاد تنفيذ أمر الاشتراك. */
    data object Resync : LinkedRoute
    data class Refused(val reason: String) : LinkedRoute
    /** يتولاه المحرك وحده. */
    data object Skip : LinkedRoute
}

fun linkedRoute(op: Op, sub: Subscription): LinkedRoute = when (op) {
    is Op.Renew -> LinkedRoute.Renew
    is Op.Enable -> when {
        !op.enabled -> LinkedRoute.Suspend
        sub.status == SubscriptionStatus.SUSPENDED -> LinkedRoute.Resume
        sub.status == SubscriptionStatus.ACTIVE -> LinkedRoute.Resync
        else -> LinkedRoute.Refused("الاشتراك غير نشط؛ جدده أولاً")
    }
    is Op.Expire -> LinkedRoute.Skip
    is Op.Dates -> LinkedRoute.Refused("المدة تأتي من الاشتراك وفواتيره؛ استعمل التجديد")
    is Op.ChangeProfile -> LinkedRoute.Refused("باقة الحساب تأتي من الاشتراك")
    is Op.Delete -> LinkedRoute.Refused("ألغِ الاشتراك أولاً ثم احذف الحساب")
    is Op.Resolve -> if (op.useApp) LinkedRoute.Resync else LinkedRoute.Refused("تاريخ هذا الحساب من الاشتراك")
    else -> LinkedRoute.Router
}
