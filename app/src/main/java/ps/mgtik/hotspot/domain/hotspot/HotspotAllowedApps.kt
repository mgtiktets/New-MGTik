package ps.mgtik.hotspot.domain.hotspot

import java.security.MessageDigest

data class HotspotAllowedApp(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val domains: List<String>
)

data class HotspotAllowedAppEntry(val path: String, val attrs: Map<String, String>)
data class HotspotAllowedFilterRule(val attrs: Map<String, String>)

data class HotspotAllowedAppsPlan(
    val routerVersion: String,
    val profileName: String,
    val profileId: String,
    val sourceList: String,
    val localList: String,
    val tagPrefix: String,
    val originalAddressList: String,
    val snapshotToken: String,
    val anchorId: String?,
    val addressEntries: List<HotspotAllowedAppEntry>,
    val dnsEntries: List<HotspotAllowedAppEntry>,
    val localEntryComments: List<String>,
    val filterRules: List<HotspotAllowedFilterRule>,
    val staleComments: Set<String>,
    val commands: List<String>,
    val warnings: List<String>,
    val blockingReason: String? = null
) {
    val isValid: Boolean get() = blockingReason == null
    val hasChanges: Boolean get() = commands.isNotEmpty()
}

object HotspotAllowedApps {
    const val PROFILE_PATH = "/ip/hotspot/user/profile"
    const val FILTER_PATH = "/ip/firewall/filter"
    const val ADDRESS_PATH = "/ip/firewall/address-list"
    const val DNS_STATIC_PATH = "/ip/dns/static"
    const val TAG = "MGTIK-HS-APP"

    private val DOMAIN = Regex("^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")
    private val APP_ID = Regex("^[a-z0-9][a-z0-9-]{0,30}$")
    private val BROAD = setOf("google.com", "googleapis.com", "gstatic.com", "googleusercontent.com",
        "facebook.com", "fbcdn.net", "cloudflare.com", "cloudfront.net", "amazonaws.com",
        "akamai.net", "akamaiedge.net", "fastly.net", "azureedge.net")

    val presets = listOf(
        HotspotAllowedApp("whatsapp", "WhatsApp", false, listOf("whatsapp.com", "whatsapp.net", "wa.me")),
        HotspotAllowedApp("telegram", "Telegram", false, listOf("telegram.org", "t.me", "telegram.me")),
        HotspotAllowedApp("youtube", "YouTube", false, listOf("youtube.com", "youtubei.googleapis.com", "googlevideo.com", "ytimg.com")),
        HotspotAllowedApp("instagram", "Instagram", false, listOf("instagram.com", "cdninstagram.com")),
        HotspotAllowedApp("tiktok", "TikTok", false, listOf("tiktok.com", "tiktokcdn.com", "tiktokv.com", "byteoversea.com"))
    )

    fun domain(value: String): String? = value.trim().lowercase().takeIf { DOMAIN.matches(it) }

    fun isValid(app: HotspotAllowedApp): Boolean =
        APP_ID.matches(app.id) && app.name.isNotBlank() && app.domains.isNotEmpty() &&
            app.domains.size <= 40 && app.domains.all { domain(it) == it } &&
            app.domains.distinct().size == app.domains.size

    fun profileKey(profileName: String): String = digest(profileName.trim()).take(12)
    fun sourceList(profileName: String) = "mgtik-hsapp-src-${profileKey(profileName)}"
    fun destinationList(profileName: String) = "mgtik-hsapp-dst-${profileKey(profileName)}"
    fun localList(profileName: String) = "mgtik-hsapp-local-${profileKey(profileName)}"
    fun tagPrefix(profileName: String) = "$TAG:${profileKey(profileName)}:"
    fun allowRuleComment(profileName: String) = "${tagPrefix(profileName)}allow"
    fun denyRuleComment(profileName: String) = "${tagPrefix(profileName)}deny"

    fun buildPlan(
        routerVersion: String,
        profileName: String,
        profileId: String,
        currentAddressList: String,
        apps: List<HotspotAllowedApp>,
        forwardRules: List<Map<String, String>>,
        addressRows: List<Map<String, String>>,
        dnsRows: List<Map<String, String>>,
        dnsRemoteAllowed: Boolean,
        ipv6DefaultRoute: Boolean,
        localNetworks: List<String> = emptyList()
    ): HotspotAllowedAppsPlan {
        val major = routerVersion.substringBefore('.').toIntOrNull()
        val source = sourceList(profileName)
        val local = localList(profileName)
        val prefix = tagPrefix(profileName)
        val active = apps.filter { it.enabled }
        val warnings = mutableListOf<String>()
        var blocker: String? = when {
            profileName.isBlank() || profileId.isBlank() -> "اختر بروفايل Hotspot موجوداً على الراوتر."
            major != 6 && major != 7 -> "إصدار RouterOS غير مدعوم: $routerVersion"
            apps.map { it.id }.distinct().size != apps.size -> "معرّفات التطبيقات مكررة."
            apps.any { !isValid(it) } -> "هناك تطبيق أو دومين غير صالح؛ استخدم أسماء نطاقات كاملة دون wildcard."
            active.isEmpty() -> "فعّل تطبيقاً واحداً على الأقل قبل تطبيق سياسة منع الإنترنت."
            currentAddressList.isNotBlank() && currentAddressList != source ->
                "البروفايل يستخدم Address List آخر ($currentAddressList). لن يتم استبداله حفاظاً على إعدادك."
            !dnsRemoteAllowed -> "DNS على الراوتر لا يسمح بطلبات العملاء. فعّل allow-remote-requests وتأكد أن عملاء Hotspot يستخدمون DNS الراوتر."
            ipv6DefaultRoute -> "يوجد مسار IPv6 افتراضي نشط. هذه النسخة تحمي IPv4 فقط؛ أوقف/عالج IPv6 أو انتظر دعم سياسة IPv6 قبل التطبيق."
            else -> null
        }

        val forward = forwardRules.filter { it["chain"] == "forward" }
        val foreignForward = forward.filterNot { it["comment"].orEmpty().startsWith(prefix) }
        val firstOwnedRule = forward.firstOrNull { it["comment"].orEmpty().startsWith(prefix) }
        val anchor = firstOwnedRule?.get(".id") ?: foreignForward.firstOrNull {
            it["action"] == "fasttrack-connection" || it["action"] == "accept"
        }?.get(".id")
        val firstOwnedIndex = forward.indexOfFirst { it["comment"].orEmpty().startsWith(prefix) }
        val firstForeignBypassIndex = forward.indexOfFirst {
            !it["comment"].orEmpty().startsWith(prefix) &&
                (it["action"] == "fasttrack-connection" || it["action"] == "accept")
        }
        if (blocker == null && firstOwnedIndex >= 0 && firstForeignBypassIndex >= 0 &&
            firstOwnedIndex > firstForeignBypassIndex) {
            blocker = "قواعد الميزة الحالية تقع بعد Accept أو FastTrack؛ لن أضيف قواعد جديدة إلى ترتيب غير آمن. راجعها يدوياً أولاً."
        }
        if (blocker == null && anchor.isNullOrBlank()) {
            blocker = "لم أجد نقطة إدراج آمنة في سلسلة forward قبل قواعد accept وFastTrack؛ لم يتم تجهيز أوامر التطبيق."
        }
        if (forward.takeWhile { it[".id"] != anchor }.any { it["action"] == "drop" || it["action"] == "reject" }) {
            warnings += "توجد قواعد منع قبل نقطة الإدراج؛ قد تمنع بعض التطبيقات حتى بعد السماح بها. لن تُعدّل هذه القواعد."
        }
        val bypassJump = forward.takeWhile { it[".id"] != anchor }.firstOrNull {
            it["action"] == "jump" && it["hotspot"]?.contains("!auth") != true
        }
        if (blocker == null && bypassJump != null) {
            blocker = "توجد قاعدة Jump عامة قبل نقطة الإدراج وقد تتجاوز قواعد السياسة؛ لن أطبّق حتى تُراجع سلسلة التوجيه هذه."
        }
        if (major == 6) warnings += "RouterOS 6 لا يستخدم wildcard في Address List؛ أضف كل اسم نطاق فرعي كاملاً إذا كان مطلوباً."
        if (major == 7) warnings += "DNS Static يستخدم match-subdomain=yes؛ يجب أن تمر استعلامات العملاء عبر DNS الراوتر."
        if (active.flatMap { it.domains }.any { domain -> BROAD.any { domain == it || domain.endsWith(".$it") } }) {
            warnings += "تتضمن القائمة نطاقات واسعة أو مشتركة؛ قد تسمح بخدمات أخرى تستضيفها عناوين IP نفسها."
        }
        warnings += "تُطبّق عضوية Source Address List عند تسجيل الدخول التالي؛ قد يحتاج المتصلون حالياً إلى إعادة الاتصال."
        warnings += "السماح مبني على عناوين IP التي تُحلّ من الدومينات؛ خدمات CDN والعناوين المشتركة قد توسّع نطاق السماح."
        warnings += "تأكد أن DHCP/Hotspot يوزّع DNS الراوتر للعملاء؛ لم أغيّر إعدادات DNS أو DHCP تلقائياً."
        warnings += "تأكد أن قواعد Input تسمح DNS من شبكة Hotspot فقط ولا تكشف DNS للإنترنت/WAN؛ لم أعدّل Input firewall."

        val desiredAddressEntries = mutableListOf<HotspotAllowedAppEntry>()
        val desiredDnsEntries = mutableListOf<HotspotAllowedAppEntry>()
        val desiredRules = mutableListOf<HotspotAllowedFilterRule>()
        val localCidrs = (listOf(
            "0.0.0.0/8", "10.0.0.0/8", "127.0.0.0/8",
            "169.254.0.0/16", "172.16.0.0/12", "192.0.0.0/24", "192.0.2.0/24",
            "192.168.0.0/16", "198.18.0.0/15", "198.51.100.0/24",
            "203.0.113.0/24", "224.0.0.0/4", "240.0.0.0/4", "255.255.255.255/32"
        ) + localNetworks).distinct()
        val localEntryComments = localCidrs.map { network -> "$prefix" + "local:${digest(network).take(10)}" }
        localCidrs.forEachIndexed { index, network ->
            desiredAddressEntries += HotspotAllowedAppEntry(ADDRESS_PATH, mapOf(
                "list" to local, "address" to network,
                "comment" to localEntryComments[index]
            ))
        }
        val appDestinationList = destinationList(profileName)
        val activeDomains = active.flatMap { it.domains }.distinct()
        activeDomains.forEach { domain ->
            val comment = "$prefix" + "domain:${digest(domain).take(10)}"
            if (major == 6) {
                desiredAddressEntries += HotspotAllowedAppEntry(ADDRESS_PATH, mapOf(
                    "list" to appDestinationList, "address" to domain, "comment" to comment
                ))
            } else {
                desiredDnsEntries += HotspotAllowedAppEntry(DNS_STATIC_PATH, mapOf(
                    "name" to domain, "match-subdomain" to "yes", "address-list" to appDestinationList,
                    "disabled" to "no", "comment" to comment
                ))
            }
        }
        desiredRules += HotspotAllowedFilterRule(mapOf(
            "chain" to "forward", "action" to "accept",
            "src-address-list" to source, "dst-address-list" to appDestinationList,
            "comment" to allowRuleComment(profileName)
        ))
        desiredRules += HotspotAllowedFilterRule(mapOf(
            "chain" to "forward", "action" to "drop",
            "src-address-list" to source, "dst-address-list" to "!$local",
            "comment" to denyRuleComment(profileName)
        ))

        val desiredComments = (desiredAddressEntries + desiredDnsEntries).mapNotNull { it.attrs["comment"] }.toSet() +
            desiredRules.mapNotNull { it.attrs["comment"] }.toSet()
        val ownedAddress = addressRows.filter { it["comment"].orEmpty().startsWith(prefix) && !isDynamic(it) }
        val ownedDns = dnsRows.filter { it["comment"].orEmpty().startsWith(prefix) }
        val ownedFilter = forwardRules.filter { it["comment"].orEmpty().startsWith(prefix) }
        val ownedRows = ownedAddress + ownedDns + ownedFilter
        val duplicateOwned = ownedRows.mapNotNull { it["comment"] }.groupingBy { it }.eachCount().filterValues { it > 1 }
        val existingByComment = ownedRows.mapNotNull { row ->
            row["comment"]?.let { it to row }
        }.toMap()
        if (blocker == null && duplicateOwned.isNotEmpty()) {
            blocker = "توجد عناصر مكررة تحمل تعليقات هذه الميزة؛ أوقف التطبيق حتى تُراجع العناصر المكررة بأمان."
        }
        if (blocker == null && currentAddressList.isBlank() &&
            addressRows.any { it["list"] == source && !isDynamic(it) && !it["comment"].orEmpty().startsWith(prefix) }) {
            blocker = "قائمة مستخدمي البروفايل موجودة مسبقاً بعناصر لا تملكها الميزة؛ لن أستخدمها أو أحذفها."
        }

        fun hasConflict(attrs: Map<String, String>): Boolean {
            val comment = attrs["comment"] ?: return true
            val old = existingByComment[comment] ?: return false
            val keys = attrs.keys - "comment"
            return old.any { (k, v) -> k in keys && !sameValue(k, attrs[k].orEmpty(), v) }
        }
        if (blocker == null) {
            val entryConflict = (desiredAddressEntries + desiredDnsEntries).any { hasConflict(it.attrs) }
            val ruleConflict = desiredRules.any { hasConflict(it.attrs) }
            if (entryConflict || ruleConflict) blocker = "يوجد عنصر يحمل تعليق MGTik نفسه لكن بخصائص مختلفة؛ أوقف التطبيق لتجنب تعديل عنصر غير مطابق."
            if (major == 7) {
                val names = desiredDnsEntries.mapNotNull { it.attrs["name"] }.toSet()
                val foreign = dnsRows.firstOrNull { it["name"]?.let(names::contains) == true && !it["comment"].orEmpty().startsWith(prefix) }
                if (foreign != null) blocker = "يوجد DNS Static مسبق للنطاق ${foreign["name"]} لا تملكه هذه الميزة؛ لن أستبدله."
            } else {
                val lists = (desiredAddressEntries.mapNotNull { it.attrs["list"] } +
                    if (major == 6) listOf(appDestinationList) else emptyList()).toSet()
                val foreign = addressRows.firstOrNull { it["list"]?.let(lists::contains) == true && !isDynamic(it) && !it["comment"].orEmpty().startsWith(prefix) }
                if (foreign != null) blocker = "قائمة الوجهة أو الشبكات المحلية مستخدمة مسبقاً بعناصر غير مملوكة للميزة؛ لن ألمسها."
            }
        }

        val desiredEntries = if (major == 6) desiredAddressEntries else desiredAddressEntries + desiredDnsEntries
        val currentOwned = ownedAddress + ownedDns
        val stale = currentOwned.mapNotNull { it["comment"] }.filter { it !in desiredComments }.toSet() +
            ownedFilter.mapNotNull { it["comment"] }.filter { it !in desiredComments }.toSet()
        val staleFilter = ownedFilter.filter { it["comment"]?.let { comment -> comment !in desiredComments } == true }
        if (blocker == null && staleFilter.isNotEmpty()) {
            blocker = "توجد قواعد Firewall قديمة مملوكة للميزة. تراجع عن السياسة الحالية أولاً قبل تغيير التطبيقات؛ لن أغيّر ترتيب القواعد تلقائياً."
        }
        val missingEntries = desiredEntries.filter { it.attrs["comment"].orEmpty() !in existingByComment }
        val missingRules = desiredRules.filter { it.attrs["comment"].orEmpty() !in existingByComment }
        val commands = mutableListOf<String>()
        missingEntries.forEach { entry ->
            commands += cli(entry.path, "add", entry.attrs)
        }
        missingRules.forEach { rule ->
            commands += cli(FILTER_PATH, "add", rule.attrs + listOfNotNull(anchor?.let { "place-before" to it }).toMap())
        }
        if (currentAddressList != source) {
            commands += cli(PROFILE_PATH, "set", mapOf("name" to profileName, "address-list" to source))
        }
        stale.forEach { comment ->
            val path = when {
                ownedFilter.any { it["comment"] == comment } -> FILTER_PATH
                ownedAddress.any { it["comment"] == comment } -> ADDRESS_PATH
                else -> DNS_STATIC_PATH
            }
            commands += "$path remove [find comment=${quote(comment)}]"
        }

        val fingerprint = buildString {
            append(routerVersion).append('|').append(profileId).append('|').append(currentAddressList).append('|')
            localCidrs.sorted().forEach { append(it).append('|') }
            (forwardRules + addressRows.filter { it["comment"].orEmpty().startsWith(prefix) } +
                dnsRows.filter { it["comment"].orEmpty().startsWith(prefix) }).forEach { row ->
                append(row.toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" }).append('|')
            }
        }
        return HotspotAllowedAppsPlan(
            routerVersion, profileName, profileId, source, local, prefix, currentAddressList, digest(fingerprint),
            anchor,
            addressEntries = missingEntries.filter { it.path == ADDRESS_PATH },
            dnsEntries = missingEntries.filter { it.path == DNS_STATIC_PATH },
            localEntryComments = localEntryComments,
            filterRules = missingRules, staleComments = stale,
            commands = if (blocker == null) commands else emptyList(),
            warnings = warnings.distinct(), blockingReason = blocker
        )
    }

    private fun sameValue(key: String, expected: String, actual: String): Boolean {
        if (key == "disabled" || key == "match-subdomain") {
            fun booleanValue(value: String) = when (value.lowercase()) {
                "yes", "true", "1" -> true
                "no", "false", "0" -> false
                else -> null
            }
            val left = booleanValue(expected)
            val right = booleanValue(actual)
            if (left != null && right != null) return left == right
        }
        return expected == actual
    }

    private fun isDynamic(row: Map<String, String>): Boolean =
        row["dynamic"] == "true" || row["dynamic"] == "yes"

    private fun cli(path: String, action: String, attrs: Map<String, String>): String =
        "$path $action " + attrs.entries.joinToString(" ") { (k, v) -> "$k=${quote(v)}" }

    private fun quote(value: String): String =
        if (value.isNotEmpty() && value.all { it.isLetterOrDigit() || it in "._:/-*@" }) value
        else "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}
