package ps.mgtik.hotspot.data.userman

import ps.mgtik.hotspot.domain.model.LimitationConflict
import ps.mgtik.hotspot.domain.model.LimitationConflictSource
import ps.mgtik.hotspot.domain.model.LimitationFieldDiff
import ps.mgtik.hotspot.domain.model.Profile

/**
 * كشف التعارض بين قيم باقة التطبيق (السرعة، حد الوقت، حد الحجم) والـ Limitation الأساسي المربوط بها على الراوتر.
 *
 * القاعدة: الفرق وحده لا يكفي لإعلان تعارض. تعديل التطبيق يكتب على الراوتر ويسجّل بصمة، فإن طابقت البصمة المسجّلة ما على الراوتر الآن
 * فالراوتر لم يُعدَّل خارج التطبيق وأي فرق مصدره التطبيق (يُعتمد الراوتر كالمعتاد). التعارض الحقيقي حين تغيّر الراوتر خارج التطبيق
 * ([LimitationConflictSource.ROUTER_CHANGED]) أو لا بصمة نحكم بها ([LimitationConflictSource.NOT_TRACKED]).
 */
object UmLimitationConflicts {

    /** رمز الخطأ: رُفضت الكتابة لأن الـ Limitation عُدِّل يدوياً على الراوتر وقيمه تخالف التطبيق (يقرّر المستخدم). */
    const val ERR_CONFLICT = "ERR_LIMITATION_CONFLICT"

    /** أسماء الحقول كما تظهر على الراوتر. */
    const val F_RX = "rate-limit-rx"
    const val F_TX = "rate-limit-tx"
    const val F_UPTIME = "uptime-limit"
    const val F_TRANSFER = "transfer-limit"

    /** حقول Firestore ← حقل الراوتر الذي تكتبه عند تعديلها. */
    val FIELD_OF_CLOUD_KEY: Map<String, String> = mapOf(
        "rate_limit_rx_kbps" to F_RX, "rate_limit_tx_kbps" to F_TX,
        "limit_uptime_seconds" to F_UPTIME, "limit_transfer_bytes" to F_TRANSFER, "quota_mb" to F_TRANSFER
    )

    /** فروق القيم بين [profile] و[primary] (null = بلا حد يعادل الصفر). [only] يحصر المقارنة في حقول بعينها. */
    fun diffs(profile: Profile, primary: UmLimitation, only: Set<String>? = null): List<LimitationFieldDiff> = buildList {
        fun want(f: String) = only == null || f in only
        if (want(F_RX) && primary.rxKbps != profile.rateLimitRxKbps)
            add(LimitationFieldDiff(F_RX, UmUnits.formatRate(profile.rateLimitRxKbps), UmUnits.formatRate(primary.rxKbps)))
        if (want(F_TX) && primary.txKbps != profile.rateLimitTxKbps)
            add(LimitationFieldDiff(F_TX, UmUnits.formatRate(profile.rateLimitTxKbps), UmUnits.formatRate(primary.txKbps)))
        val appUptime = profile.limitUptimeSeconds ?: 0L
        if (want(F_UPTIME) && (primary.uptimeSeconds ?: 0L) != appUptime)
            add(LimitationFieldDiff(F_UPTIME, uptime(appUptime), uptime(primary.uptimeSeconds ?: 0L)))
        val appTransfer = profile.ownTransferBytes ?: 0L
        if (want(F_TRANSFER) && (primary.transferBytes ?: 0L) != appTransfer)
            add(LimitationFieldDiff(F_TRANSFER, bytes(appTransfer), bytes(primary.transferBytes ?: 0L)))
    }

    fun sourceOf(recordedFingerprint: String?, primary: UmLimitation): LimitationConflictSource? = when (UmDrift.detect(recordedFingerprint, UmFingerprint.of(primary))) {
        DriftState.EXTERNAL_CHANGE -> LimitationConflictSource.ROUTER_CHANGED
        DriftState.NEVER_RECORDED -> LimitationConflictSource.NOT_TRACKED
        DriftState.IN_SYNC, DriftState.MISSING_ON_ROUTER -> null
    }

    /** تعارض الباقة [profile] مع [primary] أو null إن لم يوجد (لا فرق، أو الفرق مصدره التطبيق نفسه). */
    fun detect(profile: Profile, primary: UmLimitation, recordedFingerprint: String?, only: Set<String>? = null): LimitationConflict? {
        val d = diffs(profile, primary, only).takeIf { it.isNotEmpty() } ?: return null
        val source = sourceOf(recordedFingerprint, primary) ?: return null
        return LimitationConflict(
            profileId = profile.id, profileName = profile.displayNameAr.ifBlank { profile.linkedProfileName },
            routerProfile = profile.linkedProfileName, limitationName = primary.name, diffs = d, source = source
        )
    }

    private fun uptime(seconds: Long): String = when {
        seconds <= 0 -> "0"
        seconds % 3_600L == 0L -> "${seconds / 3_600L}h"
        seconds % 60L == 0L -> "${seconds / 60L}m"
        else -> "${seconds}s"
    }

    private fun bytes(b: Long): String = when {
        b <= 0 -> "0"
        b % 1_073_741_824L == 0L -> "${b / 1_073_741_824L} GiB"
        b % 1_048_576L == 0L -> "${b / 1_048_576L} MiB"
        else -> "$b B"
    }
}
