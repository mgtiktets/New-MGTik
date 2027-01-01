package ps.mgtik.hotspot.domain.tethering

/** قاعدة ثابتة على الراوتر. */
data class TetherRule(val path: String, val attrs: Map<String, String>)

/**
 * طبقتان، كلتاهما مقيدتان بقوائم عناوين يملؤها سكربت [RouterScriptCompiler]:
 * 1) raw/prerouting: رصد TTL ثم إسقاط حزم الأجهزة التي خلف المشترك الممنوع. الفحص هنا لأن TTL لم يُنقصه هذا الراوتر بعد؛
 *    في سلسلة forward يكون قد نقص فيطابق الهاتف نفسه.
 * 2) mangle/postrouting: ‏TTL=1 للردود المتجهة إليه، فلا يمرره لغيره.
 * 3) تغيير TTL للردود المتجهة إلى المشترك كطبقة إضافية؛ أما المنع الأساسي في raw فيسبق FastTrack.
 * لا نضيف accept قبل FastTrack لأن ذلك قد يتجاوز قواعد firewall أخرى. لم تُختبر على RouterOS 6.49.23.
 * ‏IPv4 فقط، والجهاز المعدَّل الذي يعيد ضبط TTL يتجاوزها.
 */
object EnforcementPlanner {
    const val BLOCK_LIST = "mgtik-tether-block"
    const val WATCH_LIST = "mgtik-tether-watch"
    const val TTL_HIT_LIST = "mgtik-tether-ttl"
    const val DIRECT_HIT_LIST = "mgtik-tether-direct"
    /** مرحلتا التأكد قبل اعتبار المشاركة مستمرة. */
    const val STRIKE1_LIST = "mgtik-tether-s1"
    const val STRIKE2_LIST = "mgtik-tether-s2"
    const val AUTO_LIST = "mgtik-tether-auto"
    /** الحالات المؤكدة خلال يوم، تُقرأ لاحقاً وإن كان التطبيق مغلقاً. */
    const val EVENT_LIST = "mgtik-tether-event"
    const val TAG = "MGTIK_TETHER"

    const val MANGLE = "/ip/firewall/mangle"
    const val RAW = "/ip/firewall/raw"
    const val FILTER = "/ip/firewall/filter"

    val allLists = listOf(BLOCK_LIST, WATCH_LIST, TTL_HIT_LIST, DIRECT_HIT_LIST, STRIKE1_LIST, STRIKE2_LIST, AUTO_LIST, EVENT_LIST)

    /** قيم TTL التي تصل من جهاز خلف المشترك (أنظمة تبدأ بـ 64 أو 128، خلف جهاز أو جهازين). */
    fun sharedTtls(hops: Int) = listOf(63, 127, 254, 62, 126, 253).map { it - hops }.distinct()
    fun directTtls(hops: Int) = listOf(64, 128, 255).map { it - hops }.distinct()

    /** الترتيب مهم: الرصد قبل الإسقاط حتى يبقى مرئياً بعد المنع. */
    fun rules(hops: Int): List<TetherRule> = buildList {
        fun detect(ttl: Int, list: String, timeout: String) = add(TetherRule(RAW, mapOf(
            "chain" to "prerouting", "src-address-list" to WATCH_LIST, "ttl" to "equal:$ttl",
            "action" to "add-src-to-address-list", "address-list" to list, "address-list-timeout" to timeout,
            "comment" to "$TAG:seen$ttl"
        )))
        sharedTtls(hops).forEach { detect(it, TTL_HIT_LIST, "1m") }
        directTtls(hops).forEach { detect(it, DIRECT_HIT_LIST, "2m") }
        sharedTtls(hops).forEach { ttl ->
            add(TetherRule(RAW, mapOf(
                "chain" to "prerouting", "src-address-list" to BLOCK_LIST, "ttl" to "equal:$ttl",
                "action" to "drop", "comment" to "$TAG:drop$ttl"
            )))
        }
        add(TetherRule(MANGLE, mapOf(
            "chain" to "postrouting", "dst-address-list" to BLOCK_LIST, "action" to "change-ttl",
            "new-ttl" to "set:${1 + hops}", "passthrough" to "yes", "comment" to "$TAG:ttl1"
        )))
    }
}
