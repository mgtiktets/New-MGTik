package ps.mgtik.hotspot.data.userman

/**
 * اشتقاق «الجلسات الحيّة» من قراءة جدول الجلسات الخام (دالة نقية، بلا شبكة).
 * يُستعمل من اللهجة ومن [RouterReadCoordinator] كي تتشارك الجلسات الحية وإحصاءات المستخدمين قراءة واحدة.
 */
object LiveSessionDerivation {

    /**
     * الجلسات الحيّة فقط، ومدة كل جلسة = ساعة الراوتر − وقت البداية (أدق من uptime المبلَّغ ولا تتأثر بالمنطقة الزمنية).
     * [routerNowSeconds] ساعة الراوتر وقت القراءة؛ [ageSeconds] عمر القراءة (قراءة من الكاش) يُضاف لها لتبقى المدة صحيحة.
     */
    fun fromRaw(
        sessions: List<UmSession>,
        routerNowSeconds: Long?,
        nowMs: Long,
        ageSeconds: Long = 0L
    ): List<UmSession> {
        val live = sessions.filter { it.isLive && it.username.isNotBlank() }
        if (live.isEmpty()) return live
        val now = routerNowSeconds?.plus(ageSeconds.coerceAtLeast(0L))
        return live.map { s ->
            val started = UmUnits.parseRouterDateTime(s.startedRaw)
            if (now != null && started != null && now >= started) {
                s.copy(uptimeSeconds = now - started, startedEpochSeconds = nowMs / 1000 - (now - started))
            } else s
        }
    }
}
