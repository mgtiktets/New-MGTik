package ps.mgtik.hotspot.domain.backuppolicy

import ps.mgtik.hotspot.domain.dbbackup.BackupRecord
import ps.mgtik.hotspot.domain.dbbackup.BackupStatus
import ps.mgtik.hotspot.domain.dbbackup.BackupType
import ps.mgtik.hotspot.domain.dbbackup.IntegrityState
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupFile
import ps.mgtik.hotspot.domain.routerbackup.RouterBackupRules
import ps.mgtik.hotspot.domain.routerbackup.RouterFileKind
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

enum class ItemOrigin { POLICY, MANUAL, SAFETY, UPLOADED, UNKNOWN }
enum class ItemStatus { OK, FAILED, RUNNING }

/** ملف في المجلد المحلي المختار على الهاتف. [ref] = Uri الوثيقة. */
data class LocalFileEntry(val ref: String, val name: String, val sizeBytes: Long, val modifiedMillis: Long)

/** فشل مسجَّل لعملية سياسة (نسخة لم تُنشأ فلا ملف لها). */
data class FailedEntry(val startedAtMillis: Long, val policyId: String, val policyName: String, val kind: BackupKind, val location: CopyLocation, val error: String)

data class CatalogCopy(
    val location: CopyLocation,
    /** مرجع التنفيذ: اسم الملف على الراوتر / Uri المحلي / معرّف سجل UM. */
    val ref: String,
    val displayName: String,
    val sizeBytes: Long?,
    val createdAtMillis: Long?,
    val verified: Boolean = false,
    val corrupt: Boolean = false
)

/**
 * «نسخة منطقية» واحدة قد تكون لها عدة نسخ فعلية (راوتر + هاتف + مخزن مشفّر). التجميع بالنوع والاسم الأساسي.
 * [rosVersion] إن عُرف من سجل النسخة (UM) أو من سجل تشغيل السياسة.
 */
data class CatalogItem(
    val key: String,
    val kind: BackupKind,
    val baseName: String,
    val createdAtMillis: Long,
    val origin: ItemOrigin,
    val policyId: String?,
    val status: ItemStatus,
    val error: String?,
    val copies: List<CatalogCopy>,
    val rosVersion: String = "",
    val userCount: Int? = null
) {
    fun copy(location: CopyLocation): CatalogCopy? = copies.firstOrNull { it.location == location }
    val sizeBytes: Long get() = copies.mapNotNull { it.sizeBytes }.maxOrNull() ?: 0L
    val anyCorrupt: Boolean get() = copies.any { it.corrupt }
}

object RouterClock {
    /**
     * وقت ملف الراوتر (ثوانٍ على محور ساعة الراوتر) إلى لحظة حقيقية. إن عُرفت ساعة الراوتر الآن يُحسب الفرق عنها (يتحمل اختلاف المنطقة/الضبط)،
     * وإلا يُفترض أن ساعة الراوتر بتوقيت الجهاز.
     */
    fun toMillis(createdSeconds: Long, routerNowSeconds: Long?, nowMillis: Long, zone: ZoneId): Long =
        if (routerNowSeconds != null) nowMillis - (routerNowSeconds - createdSeconds).coerceAtLeast(0L) * 1000L
        else LocalDateTime.ofEpochSecond(createdSeconds, 0, ZoneOffset.UTC).atZone(zone).toInstant().toEpochMilli()
}

object BackupCatalog {
    private val policyPrefix = Regex("^bkp-([a-z0-9]{6})-", RegexOption.IGNORE_CASE)

    /** الاسم الأساسي المقيَّس للتجميع: بلا مجلد ولا امتداد، وبلا بادئة السياسة لنسخ UM المصدَّرة (اسمها بادئة + اسم السجل). */
    fun baseKey(name: String, kind: BackupKind): String {
        var n = name.substringAfterLast('/').substringBeforeLast('.', name.substringAfterLast('/')).lowercase()
        if (kind == BackupKind.UM_DATABASE) n = n.replace(policyPrefix, "")
        return n
    }

    fun policyIdOf(name: String, policies: List<BackupPolicy>): String? {
        val short = policyPrefix.find(name.substringAfterLast('/'))?.groupValues?.get(1)?.lowercase() ?: return null
        return policies.firstOrNull { PolicyMath.shortId(it.id) == short }?.id ?: "?$short"
    }

    fun build(
        um: List<BackupRecord>,
        router: List<RouterBackupFile>,
        local: List<LocalFileEntry>,
        failures: List<FailedEntry>,
        policies: List<BackupPolicy>,
        rosByName: Map<String, String>,
        routerNowSeconds: Long?,
        nowMillis: Long,
        zone: ZoneId
    ): List<CatalogItem> {
        data class Acc(val kind: BackupKind, val base: String, val copies: MutableList<CatalogCopy> = mutableListOf(), var created: Long = 0L,
                       var origin: ItemOrigin = ItemOrigin.UNKNOWN, var policy: String? = null, var status: ItemStatus = ItemStatus.OK,
                       var error: String? = null, var ros: String = "", var users: Int? = null)
        val acc = LinkedHashMap<String, Acc>()
        fun slot(kind: BackupKind, name: String): Acc = acc.getOrPut("${kind.tag}:${baseKey(name, kind)}") { Acc(kind, baseKey(name, kind)) }

        for (r in um) {
            val a = slot(BackupKind.UM_DATABASE, r.name)
            a.created = maxOf(a.created, r.createdAtMillis)
            a.origin = when (r.type) {
                BackupType.SCHEDULED -> ItemOrigin.POLICY
                BackupType.MANUAL -> ItemOrigin.MANUAL
                BackupType.UPLOADED -> ItemOrigin.UPLOADED
                BackupType.SAFETY -> ItemOrigin.SAFETY
            }
            r.slotKey?.takeIf { it.startsWith("pol-") }?.let { sk ->
                val short = sk.removePrefix("pol-").substringBefore('-')
                a.policy = policies.firstOrNull { PolicyMath.shortId(it.id) == short }?.id
            }
            a.status = when (r.status) { BackupStatus.READY -> ItemStatus.OK; BackupStatus.RUNNING -> ItemStatus.RUNNING; BackupStatus.FAILED -> ItemStatus.FAILED }
            a.error = r.error
            a.ros = r.routerOsVersion
            a.users = r.userCount
            if (r.status == BackupStatus.READY) a.copies += CatalogCopy(
                CopyLocation.DEVICE_VAULT, r.id, r.name + ".umb", r.sizeBytes, r.createdAtMillis,
                verified = r.integrity == IntegrityState.VERIFIED, corrupt = r.integrity == IntegrityState.CORRUPT
            )
        }
        for (f in router) {
            val kind = if (f.kind == RouterFileKind.BINARY) BackupKind.ROUTER_BINARY else BackupKind.ROUTER_SCRIPT
            val a = slot(kind, f.name)
            val at = f.createdAtSeconds?.let { RouterClock.toMillis(it, routerNowSeconds, nowMillis, zone) }
            if (at != null) a.created = maxOf(a.created, at)
            classifyByName(f.name, policies, a.origin).let { (o, p) -> if (a.origin == ItemOrigin.UNKNOWN) a.origin = o; if (a.policy == null) a.policy = p }
            rosByName[baseKey(f.name, kind)]?.let { if (a.ros.isBlank()) a.ros = it }
            a.copies += CatalogCopy(CopyLocation.ROUTER, f.name, f.name, f.sizeBytes, at)
        }
        for (l in local) {
            val kind = RouterBackupRules.kindOf(l.name)?.let { if (it == RouterFileKind.BINARY) BackupKind.ROUTER_BINARY else BackupKind.ROUTER_SCRIPT }
                ?: if (l.name.endsWith(".umb", ignoreCase = true)) BackupKind.UM_DATABASE else continue
            val a = slot(kind, l.name)
            if (l.modifiedMillis > 0) a.created = maxOf(a.created, l.modifiedMillis)
            classifyByName(l.name, policies, a.origin).let { (o, p) -> if (a.origin == ItemOrigin.UNKNOWN) a.origin = o; if (a.policy == null) a.policy = p }
            a.copies += CatalogCopy(CopyLocation.LOCAL_FOLDER, l.ref, l.name, l.sizeBytes, l.modifiedMillis.takeIf { it > 0 })
        }
        val items = acc.values.map { a ->
            CatalogItem(
                key = "${a.kind.tag}:${a.base}", kind = a.kind, baseName = a.base, createdAtMillis = a.created, origin = a.origin, policyId = a.policy,
                status = a.status, error = a.error, copies = a.copies.sortedBy { it.location.ordinal }, rosVersion = a.ros, userCount = a.users
            )
        }
        // UM فاشل/جارٍ بلا نسخة فعلية يبقى ظاهراً بحالته؛ والباقي (راوتر/هاتف) سليم بحكم وجود الملف
        val failed = failures.filterNot { it.kind == BackupKind.UM_DATABASE && it.location == CopyLocation.DEVICE_VAULT }.map { f ->
            CatalogItem(
                key = "fail:${f.startedAtMillis}:${f.kind.tag}:${f.location.ordinal}", kind = f.kind, baseName = f.policyName, createdAtMillis = f.startedAtMillis,
                origin = ItemOrigin.POLICY, policyId = f.policyId, status = ItemStatus.FAILED, error = f.error, copies = emptyList()
            )
        }
        return (items + failed).sortedByDescending { it.createdAtMillis }
    }

    private fun classifyByName(name: String, policies: List<BackupPolicy>, current: ItemOrigin): Pair<ItemOrigin, String?> {
        val n = name.substringAfterLast('/')
        policyIdOf(n, policies)?.let { return ItemOrigin.POLICY to it.takeUnless { id -> id.startsWith("?") } }
        if (n.startsWith("safety-", ignoreCase = true)) return ItemOrigin.SAFETY to null
        if (current != ItemOrigin.UNKNOWN) return current to null
        return ItemOrigin.MANUAL to null
    }
}
