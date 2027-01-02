package ps.mgtik.hotspot.data.hotspot

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApp
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApps
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedAppsPlan
import javax.inject.Inject
import javax.inject.Singleton

data class HotspotPolicyProfile(val id: String, val name: String, val addressList: String)

data class HotspotAllowedAppsSnapshot(
    val version: String,
    val profiles: List<HotspotPolicyProfile>,
    val forwardRules: List<Map<String, String>>,
    val addressRows: List<Map<String, String>>,
    val dnsRows: List<Map<String, String>>,
    val localNetworks: List<String>,
    val dnsRemoteAllowed: Boolean,
    val ipv6DefaultRoute: Boolean
)

data class HotspotAllowedAppsApplied(val profileName: String, val profileId: String, val sourceList: String)

@Singleton
class HotspotAllowedAppsRouter @Inject constructor(
    private val connections: RouterConnectionManager
) {
    suspend fun profiles(config: RouterConfig) = connections.execute(config, kind = RouterOpKind.BULK) { api ->
        rows(api, HotspotAllowedApps.PROFILE_PATH).mapNotNull { row ->
            val name = row["name"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val id = row[".id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            HotspotPolicyProfile(id, name, row["address-list"].orEmpty())
        }
    }

    suspend fun preview(
        config: RouterConfig,
        profileName: String,
        apps: List<HotspotAllowedApp>
    ) = connections.execute(config, kind = RouterOpKind.BULK) { api ->
        val snapshot = readSnapshot(api)
        val profile = snapshot.profiles.firstOrNull { it.name == profileName }
            ?: error("بروفايل Hotspot غير موجود على الراوتر؛ حدّث القائمة.")
        buildPlan(snapshot, profile, apps)
    }

    suspend fun apply(
        config: RouterConfig,
        expected: HotspotAllowedAppsPlan,
        apps: List<HotspotAllowedApp>
    ) = connections.execute(config, kind = RouterOpKind.BULK) { api ->
        require(expected.isValid) { expected.blockingReason ?: "المعاينة غير صالحة" }
        require(expected.hasChanges) { "لا توجد تغييرات جديدة لتطبيقها." }
        val before = readSnapshot(api)
        val profile = before.profiles.firstOrNull { it.name == expected.profileName }
            ?: error("اختفى بروفايل Hotspot قبل التطبيق.")
        val fresh = buildPlan(before, profile, apps)
        check(fresh.isValid) { fresh.blockingReason ?: "لم تعد المعاينة صالحة." }
        check(fresh.snapshotToken == expected.snapshotToken) {
            "تغيرت إعدادات الراوتر منذ المعاينة؛ حدّث المعاينة وراجع الأوامر مجدداً."
        }

        val addedComments = mutableSetOf<String>()
        val removedRows = mutableListOf<Pair<String, Map<String, String>>>()
        var profileChanged = false
        try {
            (fresh.addressEntries + fresh.dnsEntries).forEach { entry ->
                addedComments += entry.attrs.getValue("comment")
                api.add(entry.path, entry.attrs)
            }
            fresh.filterRules.forEach { rule ->
                val attrs = rule.attrs + listOfNotNull(fresh.anchorId?.let { "place-before" to it }).toMap()
                addedComments += rule.attrs.getValue("comment")
                api.add(HotspotAllowedApps.FILTER_PATH, attrs)
            }

            if (profile.addressList != fresh.sourceList) {
                profileChanged = true
                api.set(HotspotAllowedApps.PROFILE_PATH, profile.id, mapOf("address-list" to fresh.sourceList))
            }

            // تزال العناصر القديمة المملوكة لنا فقط بعد إضافة البدائل الجديدة.
            fresh.staleComments.forEach { comment ->
                val paths = listOf(
                    HotspotAllowedApps.FILTER_PATH,
                    HotspotAllowedApps.ADDRESS_PATH,
                    HotspotAllowedApps.DNS_STATIC_PATH
                )
                paths.forEach { path ->
                    rows(api, path).filter { it["comment"] == comment && (path != HotspotAllowedApps.ADDRESS_PATH || !isDynamic(it)) }.forEach { row ->
                        val id = row[".id"]
                        if (id != null) {
                            removedRows += path to row
                            api.remove(path, id)
                        }
                    }
                }
            }
            verifyApplied(api, fresh, apps)
            HotspotAllowedAppsApplied(fresh.profileName, fresh.profileId, fresh.sourceList)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                rollbackPartial(api, fresh, addedComments, removedRows, profileChanged)
            }
            throw cancelled
        } catch (e: Exception) {
            withContext(NonCancellable) {
                rollbackPartial(api, fresh, addedComments, removedRows, profileChanged)
            }
            throw e
        }
    }

    suspend fun rollback(
        config: RouterConfig,
        profileName: String,
        sourceList: String,
        originalAddressList: String
    ) = connections.execute(config, kind = RouterOpKind.BULK) { api ->
        // Once rollback starts, finish the ordered cleanup even if the screen coroutine is cancelled.
        withContext(NonCancellable) {
            val profile = rows(api, HotspotAllowedApps.PROFILE_PATH).firstOrNull { it["name"] == profileName }
                ?: error("بروفايل Hotspot لم يعد موجوداً؛ لم تُحذف أي قاعدة.")
        val currentProfileId = profile[".id"] ?: error("تعذر تحديد معرّف البروفايل الحالي.")
        check(profile["address-list"].orEmpty() == sourceList) {
            "تغيرت خاصية address-list يدوياً بعد التطبيق؛ لم أعدّل البروفايل أو القواعد."
        }
        removeOwned(api, profileName)
        val prefix = HotspotAllowedApps.tagPrefix(profileName)
        val remaining = listOf(HotspotAllowedApps.FILTER_PATH, HotspotAllowedApps.ADDRESS_PATH, HotspotAllowedApps.DNS_STATIC_PATH)
            .any { path -> rows(api, path).any { it["comment"].orEmpty().startsWith(prefix) && (path != HotspotAllowedApps.ADDRESS_PATH || !isDynamic(it)) } }
        check(!remaining) { "بقيت عناصر مملوكة للميزة على الراوتر؛ لم أغيّر خاصية البروفايل." }
        api.set(HotspotAllowedApps.PROFILE_PATH, currentProfileId, mapOf("address-list" to originalAddressList))
        val verified = rows(api, HotspotAllowedApps.PROFILE_PATH).firstOrNull { it[".id"] == currentProfileId }
            check(verified?.get("address-list").orEmpty() == originalAddressList) {
                "لم يثبت استرجاع address-list إلى قيمته السابقة."
            }
        }
    }

    private suspend fun readSnapshot(api: RouterApi): HotspotAllowedAppsSnapshot {
        val version = api.print("/system/resource", props = listOf("version")).firstOrNull()?.string("version")
            ?: error("تعذر قراءة إصدار RouterOS.")
        val profiles = rows(api, HotspotAllowedApps.PROFILE_PATH).mapNotNull { row ->
            val name = row["name"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val id = row[".id"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            HotspotPolicyProfile(id, name, row["address-list"].orEmpty())
        }
        val forward = rows(api, HotspotAllowedApps.FILTER_PATH)
        val address = rows(api, HotspotAllowedApps.ADDRESS_PATH)
        val localNetworks = rows(api, "/ip/address").mapNotNull { row -> ipv4Network(row["address"]) }.distinct()
        val major = version.substringBefore('.').toIntOrNull()
        val dns = if (major == 7) rows(api, HotspotAllowedApps.DNS_STATIC_PATH) else emptyList()
        val dnsRemote = api.print("/ip/dns", props = listOf("allow-remote-requests")).firstOrNull()?.string("allow-remote-requests") == "true"
        val ipv6Default = api.print("/ipv6/route", props = listOf("dst-address", "disabled", "active")).any { row ->
            row.string("dst-address") == "::/0" &&
                row.string("disabled") != "true" && row.string("disabled") != "yes" &&
                row.string("active") != "false"
        }
        return HotspotAllowedAppsSnapshot(version, profiles, forward, address, dns, localNetworks, dnsRemote, ipv6Default)
    }

    private fun buildPlan(
        snapshot: HotspotAllowedAppsSnapshot,
        profile: HotspotPolicyProfile,
        apps: List<HotspotAllowedApp>
    ) = HotspotAllowedApps.buildPlan(
        routerVersion = snapshot.version,
        profileName = profile.name,
        profileId = profile.id,
        currentAddressList = profile.addressList,
        apps = apps,
        forwardRules = snapshot.forwardRules,
        addressRows = snapshot.addressRows,
        dnsRows = snapshot.dnsRows,
        dnsRemoteAllowed = snapshot.dnsRemoteAllowed,
        ipv6DefaultRoute = snapshot.ipv6DefaultRoute,
        localNetworks = snapshot.localNetworks
    )

    private suspend fun verifyApplied(
        api: RouterApi,
        plan: HotspotAllowedAppsPlan,
        apps: List<HotspotAllowedApp>
    ) {
        val profile = rows(api, HotspotAllowedApps.PROFILE_PATH).firstOrNull { it[".id"] == plan.profileId }
        check(profile?.get("address-list") == plan.sourceList) { "لم يتم تثبيت قائمة مستخدمي البروفايل." }

        val filter = rows(api, HotspotAllowedApps.FILTER_PATH)
        val allowComment = HotspotAllowedApps.allowRuleComment(plan.profileName)
        val denyComment = HotspotAllowedApps.denyRuleComment(plan.profileName)
        val allow = filter.firstOrNull { it["comment"] == allowComment }
        check(
            allow != null && allow["chain"] == "forward" && allow["action"] == "accept" &&
                allow["src-address-list"] == plan.sourceList &&
                allow["dst-address-list"] == HotspotAllowedApps.destinationList(plan.profileName)
        ) { "لم تظهر قاعدة السماح الموحدة للتطبيقات بخصائصها الصحيحة." }
        val deny = filter.firstOrNull { it["comment"] == denyComment }
        check(
            deny != null && deny["chain"] == "forward" && deny["action"] == "drop" &&
                deny["src-address-list"] == plan.sourceList &&
                deny["dst-address-list"] == "!${plan.localList}"
        ) { "قاعدة المنع لا تحافظ على الوصول إلى الشبكات المحلية أو لا تطابق قائمة مستخدمي البروفايل." }
        val allowIndex = filter.indexOfFirst { it["comment"] == allowComment }
        val denyIndex = filter.indexOfFirst { it["comment"] == denyComment }
        val foreignAnchorIndex = filter.indexOfFirst { row ->
            row["chain"] == "forward" &&
                !row["comment"].orEmpty().startsWith(plan.tagPrefix) &&
                (row["action"] == "accept" || row["action"] == "fasttrack-connection")
        }
        check(allowIndex >= 0 && allowIndex < denyIndex &&
            (foreignAnchorIndex < 0 || denyIndex < foreignAnchorIndex)) {
            "ترتيب السماح والمنع ليس قبل FastTrack وAccept كما هو مطلوب."
        }

        val addressRows = rows(api, HotspotAllowedApps.ADDRESS_PATH)
        check(plan.localEntryComments.all { comment ->
            addressRows.any { it["comment"] == comment && it["list"] == plan.localList }
        }) {
            "لم يتم التحقق من قوائم الشبكات المحلية المستثناة من المنع."
        }
        val activeDomains = apps.filter { it.enabled }.flatMap { it.domains }.distinct()
        val domainRows = rows(
            api,
            if (plan.routerVersion.startsWith("6.")) HotspotAllowedApps.ADDRESS_PATH else HotspotAllowedApps.DNS_STATIC_PATH
        )
        val destination = HotspotAllowedApps.destinationList(plan.profileName)
        check(activeDomains.all { domain ->
            val comment = "${plan.tagPrefix}domain:${domainHash(domain)}"
            domainRows.any { row ->
                row["comment"] == comment && if (plan.routerVersion.startsWith("6.")) {
                    row["list"] == destination && row["address"] == domain
                } else {
                    row["name"] == domain && row["address-list"] == destination &&
                        (row["match-subdomain"] == "yes" || row["match-subdomain"] == "true") &&
                        row["disabled"] != "yes" && row["disabled"] != "true"
                }
            }
        }) { "لم يتم التحقق من جميع الدومينات وقوائم الوجهة على الراوتر." }
    }

    private fun domainHash(domain: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(domain.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(10)

    private suspend fun rollbackPartial(
        api: RouterApi,
        plan: HotspotAllowedAppsPlan,
        addedComments: Set<String>,
        removedRows: List<Pair<String, Map<String, String>>>,
        profileChanged: Boolean
    ) {
        listOf(HotspotAllowedApps.FILTER_PATH, HotspotAllowedApps.ADDRESS_PATH, HotspotAllowedApps.DNS_STATIC_PATH).forEach { path ->
            rows(api, path).filter { row -> row["comment"]?.let(addedComments::contains) == true && (path != HotspotAllowedApps.ADDRESS_PATH || !isDynamic(row)) }.forEach { row ->
                row[".id"]?.let { api.remove(path, it) }
            }
        }
        removedRows.forEach { (path, row) ->
            val comment = row["comment"]
            val stillPresent = comment != null && rows(api, path).any {
                it["comment"] == comment && (path != HotspotAllowedApps.ADDRESS_PATH || !isDynamic(it))
            }
            val attrs = restorable(path, row)
            if (!stillPresent && attrs.isNotEmpty()) api.add(path, attrs)
        }
        if (profileChanged) {
            val current = rows(api, HotspotAllowedApps.PROFILE_PATH).firstOrNull { it[".id"] == plan.profileId }
            if (current?.get("address-list") == plan.sourceList) {
                api.set(HotspotAllowedApps.PROFILE_PATH, plan.profileId, mapOf("address-list" to plan.originalAddressList))
            }
        }
    }

    private fun restorable(path: String, row: Map<String, String>): Map<String, String> {
        val allowed = when (path) {
            HotspotAllowedApps.FILTER_PATH -> setOf("chain", "action", "src-address-list", "dst-address-list", "comment", "disabled")
            HotspotAllowedApps.ADDRESS_PATH -> setOf("list", "address", "comment", "timeout", "disabled")
            HotspotAllowedApps.DNS_STATIC_PATH -> setOf("name", "match-subdomain", "address-list", "disabled", "comment", "ttl", "type")
            else -> emptySet()
        }
        return row.filterKeys { it in allowed }
    }

    private suspend fun removeOwned(api: RouterApi, profileName: String) {
        val prefix = HotspotAllowedApps.tagPrefix(profileName)
        listOf(HotspotAllowedApps.FILTER_PATH, HotspotAllowedApps.ADDRESS_PATH, HotspotAllowedApps.DNS_STATIC_PATH).forEach { path ->
            rows(api, path).filter { it["comment"].orEmpty().startsWith(prefix) && (path != HotspotAllowedApps.ADDRESS_PATH || !isDynamic(it)) }.forEach { row ->
                row[".id"]?.let { api.remove(path, it) }
            }
        }
    }

    private fun isDynamic(row: Map<String, String>): Boolean =
        row["dynamic"] == "true" || row["dynamic"] == "yes"

    private fun ipv4Network(cidr: String?): String? {
        if (cidr.isNullOrBlank()) return null
        val parts = cidr.split('/')
        val octets = parts.first().split('.').mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return null
        val prefix = parts.getOrNull(1)?.toIntOrNull() ?: 32
        if (prefix !in 0..32) return null
        val value = octets.fold(0L) { acc, octet -> (acc shl 8) or octet.toLong() }
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val network = value and mask
        val address = listOf(24, 16, 8, 0).joinToString(".") { shift -> ((network shr shift) and 255).toString() }
        return "$address/$prefix"
    }

    /**
     * Keep RouterOS reads narrow: these tables can be large, and the policy planner only
     * needs the fields below. This reduces wire payload on both API and REST transports.
     */
    private fun properties(path: String): List<String> = when (path) {
        HotspotAllowedApps.PROFILE_PATH -> listOf(".id", "name", "address-list")
        HotspotAllowedApps.FILTER_PATH -> listOf(".id", "chain", "action", "src-address-list", "dst-address-list", "comment", "disabled", "hotspot")
        HotspotAllowedApps.ADDRESS_PATH -> listOf(".id", "list", "address", "comment", "dynamic", "timeout", "disabled")
        HotspotAllowedApps.DNS_STATIC_PATH -> listOf(".id", "name", "match-subdomain", "address-list", "disabled", "comment", "ttl", "type")
        "/ip/address" -> listOf("address")
        "/ipv6/route" -> listOf("dst-address", "disabled", "active")
        else -> emptyList()
    }

    private suspend fun rows(api: RouterApi, path: String): List<Map<String, String>> =
        api.print(path, props = properties(path)).map { item ->
            item.entries.mapNotNull { (key, value) ->
                (value as? JsonPrimitive)?.content?.let { key to it }
            }.toMap()
        }
}
