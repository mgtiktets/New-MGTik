package ps.mgtik.hotspot.data.hotspot

import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.usecase.ConnectionStatus
import ps.mgtik.hotspot.domain.usecase.LiveSessionRules
import ps.mgtik.hotspot.domain.usecase.UserStatus
import ps.mgtik.hotspot.domain.usecase.UserStatusResolver

/**
 * يحوّل صف `/ip/hotspot/user` إلى لقطة العدّادات المشتركة ثم يحسب حالته بالنظام الموحّد.
 * حقائق Hotspot (لا افتراضات): لا تاريخ بداية ولا تاريخ انتهاء على المستخدم، فلا وقت بدء ولا صلاحية؛ و«منتهٍ» لا يأتي إلا من استنفاد
 * limit-uptime / limit-bytes-*؛ العدّادات تراكمية منذ آخر تصفير (usageIsAllTime)؛ bytes-in = ما أرسله المستخدم (رفع)، bytes-out = ما استقبله (تنزيل).
 * حد 0 أو فارغ = بلا حد. لا أمر معلّق في Hotspot.
 */
object HotspotUserStats {
    /** Router counters are non-negative; saturate instead of wrapping at Long.MAX_VALUE. */
    /** Returns null when an extension is negative or would overflow the RouterOS uptime value. */
    fun extendedUptimeSeconds(current: Long, extension: Long): Long? =
        if (current <= 0L || extension < 0L || current > Long.MAX_VALUE - extension) null else current + extension

    fun totalBytes(u: HotspotUser): Long {
        val upload = u.bytesIn.coerceAtLeast(0L)
        val download = u.bytesOut.coerceAtLeast(0L)
        return if (Long.MAX_VALUE - upload < download) Long.MAX_VALUE else upload + download
    }

    fun snapshot(u: HotspotUser): RouterUserSnapshot = RouterUserSnapshot(
        disabled = u.disabled,
        limitUptimeSeconds = LiveSessionRules.parseUptimeSeconds(u.limitUptime)?.takeIf { it > 0 },
        limitTransferBytes = u.limitBytesTotal.takeIf { it > 0 },
        limitDownloadBytes = u.limitBytesOut.takeIf { it > 0 },
        limitUploadBytes = u.limitBytesIn.takeIf { it > 0 },
        usedUptimeSeconds = LiveSessionRules.parseUptimeSeconds(u.uptime),
        usedBytes = totalBytes(u),
        usedDownloadBytes = u.bytesOut,
        usedUploadBytes = u.bytesIn,
        usageIsAllTime = true
    )

    fun status(u: HotspotUser): UserStatus? = UserStatusResolver.resolve(u.disabled, pending = false, snapshot = snapshot(u))

    /** [sessions] = null أو غير مقروءة ⇒ UNKNOWN (لا «غير متصل» دون قراءة). المطابقة باسم المستخدم دون حساسية للأحرف. */
    fun connection(u: HotspotUser, sessions: List<HotspotSession>?): ConnectionStatus =
        ConnectionStatus.of(sessions != null, sessions?.any { it.user.equals(u.name, ignoreCase = true) } == true)
}
