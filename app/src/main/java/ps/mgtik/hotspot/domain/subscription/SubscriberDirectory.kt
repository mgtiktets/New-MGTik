package ps.mgtik.hotspot.domain.subscription

import ps.mgtik.hotspot.domain.model.AccountSource
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SubscriptionStatus
import java.time.Duration
import java.time.Instant

/** حساب PPP على الراوتر كما يظهر في قائمة «غير مربوط». */
data class PppAccount(val name: String, val profile: String, val disabled: Boolean)

/** شخص واحد بكل اشتراكاته. */
data class Subscriber(
    val key: String,
    val name: String,
    val phone: String,
    val subscriptions: List<Subscription>,
    val endingSoon: Boolean,
    val debtMinor: Long,
    val pending: Boolean
)

/** قواعد نقية لشاشة المشتركين ولربط مركز البرودباند بالاشتراكات. */
object SubscriberDirectory {
    const val ENDING_DAYS = 3L

    /** الاشتراك القائم (غير الملغى) الذي يملك هذا الحساب، إن وُجد. */
    fun linked(subs: List<Subscription>, username: String, source: AccountSource): Subscription? =
        subs.filter { it.source == source && it.customerUsername == username && it.status != SubscriptionStatus.CANCELLED }
            .maxByOrNull { it.createdAt }

    fun endingSoon(s: Subscription, now: Instant): Boolean {
        if (s.status != SubscriptionStatus.ACTIVE) return false
        val end = SubscriptionRules.parse(s.expiresAt) ?: return false
        return Duration.between(now, end) <= Duration.ofDays(ENDING_DAYS)
    }

    fun debtMinor(s: Subscription): Long = (s.totalInvoicedMinor - s.totalPaidMinor).coerceAtLeast(0)

    /**
     * يجمع الاشتراكات حسب الهاتف الموحّد ([phoneKey])؛ من بلا هاتف موثوق يبقى وحده (لا دمج بالتخمين بالأسماء).
     * الملغى يبقى ظاهراً إن كان عليه دين.
     */
    fun group(subs: List<Subscription>, now: Instant, phoneKey: (String) -> String?): List<Subscriber> =
        subs.filter { it.status != SubscriptionStatus.CANCELLED || debtMinor(it) > 0 }
            .groupBy { phoneKey(it.customerPhone) ?: "sub:${it.id}" }
            .map { (key, list) ->
                val latest = list.maxBy { it.createdAt }
                Subscriber(
                    key = key,
                    name = latest.customerName.ifBlank { latest.customerUsername },
                    phone = latest.customerPhone,
                    subscriptions = list.sortedByDescending { it.createdAt },
                    endingSoon = list.any { endingSoon(it, now) },
                    debtMinor = list.sumOf { debtMinor(it) },
                    pending = list.any { it.pendingOp != null }
                )
            }.sortedBy { it.name.lowercase() }

    /** حسابات PPP التي لا يملكها أي اشتراك قائم. */
    fun unlinked(accounts: List<PppAccount>, subs: List<Subscription>): List<PppAccount> {
        val taken = subs.filter { it.status != SubscriptionStatus.CANCELLED }.map { it.customerUsername }.toSet()
        return accounts.filter { it.name !in taken }.sortedBy { it.name.lowercase() }
    }
}
