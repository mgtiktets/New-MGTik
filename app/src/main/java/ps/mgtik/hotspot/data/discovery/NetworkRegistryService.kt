package ps.mgtik.hotspot.data.discovery

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.data.local.dao.NetDeviceDao
import ps.mgtik.hotspot.data.local.dao.NetRegistryDao
import ps.mgtik.hotspot.data.local.entity.NetDeviceEntity
import ps.mgtik.hotspot.data.local.entity.NetPresenceEntity
import ps.mgtik.hotspot.data.local.entity.NetRegistryEntity
import ps.mgtik.hotspot.discovery.access.AccessOptions
import ps.mgtik.hotspot.discovery.access.AdoptionDecision
import ps.mgtik.hotspot.discovery.access.AdoptionPolicy
import ps.mgtik.hotspot.discovery.access.AdoptionSettings
import ps.mgtik.hotspot.discovery.access.Endpoint
import ps.mgtik.hotspot.discovery.core.MacClass
import ps.mgtik.hotspot.discovery.id.DeviceKind
import ps.mgtik.hotspot.discovery.id.EvSource
import ps.mgtik.hotspot.discovery.id.Fact
import ps.mgtik.hotspot.discovery.id.FactStatus
import ps.mgtik.hotspot.discovery.id.Field
import ps.mgtik.hotspot.discovery.id.Level
import ps.mgtik.hotspot.discovery.id.PortProbe
import ps.mgtik.hotspot.discovery.id.ProbeTarget
import ps.mgtik.hotspot.discovery.monitor.PresenceState
import javax.inject.Inject
import javax.inject.Singleton

data class AdoptionCandidate(val device: NetDeviceEntity, val kind: DeviceKind, val decision: AdoptionDecision)

/**
 * سجل الأجهزة المسجَّلة: تسجيل/اعتماد/تسمية/تصنيف/إلغاء، وإجراءات الوصول، واقتراحات الاعتماد.
 * الهوية ثابتة عبر تغيّر IP (المفتاح routerId|MAC). إلغاء التسجيل يحذف إعدادات المراقبة ويُبقي تاريخ الانقطاعات والأحداث.
 * التسجيل التلقائي معطّل افتراضياً (تفعيله يدوي) ولا يشمل غير أجهزة البنية بنوع موثوق وMAC عام ثابت.
 */
@Singleton
class NetworkRegistryService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val registry: NetRegistryDao,
    private val devices: NetDeviceDao,
    private val settings: DiscoverySettingsStore
) {
    private val prefs get() = context.getSharedPreferences("nd_prefs", Context.MODE_PRIVATE)
    var autoRegister: Boolean
        get() = prefs.getBoolean("auto_register", false)
        set(v) { prefs.edit().putBoolean("auto_register", v).apply() }

    private fun kindOf(s: String?): DeviceKind? = s?.let { runCatching { DeviceKind.valueOf(it) }.getOrNull() }
    private fun lvl(s: String) = runCatching { Level.valueOf(s) }.getOrDefault(Level.UNKNOWN)

    /** منافذ الإدارة المفتوحة: من أدلة التعرف المحفوظة، ثم فحص اتصال خفيف (4 منافذ) إن توفر IP. */
    private suspend fun discoverPorts(d: NetDeviceEntity): List<Int> {
        val fromEvidence = devices.evidenceOf(d.deviceKey).mapNotNull { it.value?.takeIf { v -> v.startsWith("tcp-open=") }?.substringAfter('=')?.toIntOrNull() }
        val ip = d.primaryIp
        if (ip == null || d.presence != "PRESENT") return fromEvidence.distinct()
        val probed = withContext(Dispatchers.IO) { PortProbe().probe(ProbeTarget(ip)).facts.mapNotNull { it.value?.takeIf { v -> v.startsWith("tcp-open=") }?.substringAfter('=')?.toIntOrNull() } }
        return (fromEvidence + probed).distinct().sorted()
    }

    suspend fun register(deviceKey: String, name: String? = null, category: DeviceKind? = null, critical: Boolean = false, monitored: Boolean = true, auto: Boolean = false, userUrl: String? = null, notes: String? = null): Boolean {
        val d = devices.device(deviceKey) ?: return false
        val existing = registry.registry(deviceKey)
        val now = System.currentTimeMillis()
        val ports = discoverPorts(d)
        // Null means "not supplied": keep operator data already saved on the device/registry.
        // An explicit blank string still clears a text field.
        val savedName = if (name == null) existing?.displayName ?: d.userName else name.trim().ifBlank { null }
        val savedCategory = category?.name ?: existing?.category ?: d.userKind
        val savedNotes = if (notes == null) existing?.notes ?: d.userNote else notes.trim().ifBlank { null }
        registry.upsert(NetRegistryEntity(
            deviceKey, d.routerId, savedName, savedCategory, existing?.monitored ?: monitored,
            existing?.critical ?: critical, if (auto) "AUTO" else "MANUAL", existing?.adoptedAt ?: now,
            AccessOptions.sanitizeUrl(userUrl ?: existing?.userUrl), ports.joinToString(",").ifBlank { existing?.mgmtPorts.orEmpty() }, savedNotes
        ))
        // تأكيد المستخدم/التسمية تُغذّي سجل الهوية (للنوع فقط؛ لا تعميم على أجهزة أخرى).
        // If the source row disappeared between the initial read and this write, do not leave a phantom registry entry.
        if (devices.setUserFields(deviceKey, savedName, savedCategory, savedNotes, now) == 0) {
            if (existing != null) registry.upsert(existing) else registry.unregister(deviceKey)
            return false
        }
        // حالة حضور أولية: لا تُحتسب «اختفاء» لجهاز لم يُرَ بعد تسجيله
        if (registry.presenceOf(d.routerId).none { it.deviceKey == deviceKey }) {
            val online = d.presence == "PRESENT"
            registry.upsertPresence(listOf(NetPresenceEntity(deviceKey, if (online) PresenceState.ONLINE.name else PresenceState.UNKNOWN.name, if (online) now else 0L, d.primaryIp, 0, null, false, 0L, "", false, 0, now)))
        }
        return true
    }

    /** تسجيل الجهاز مع تفعيل المراقبة صراحةً، حتى لو كان مسجلاً سابقاً مع إيقافها. */
    suspend fun registerAndMonitor(deviceKey: String, name: String? = null, category: DeviceKind? = null, notes: String? = null): Boolean {
        if (!register(deviceKey, name = name, category = category, monitored = true, notes = notes)) return false
        val current = registry.registry(deviceKey) ?: return false
        return update(deviceKey, current.displayName, category, current.critical, true, current.userUrl, current.notes)
    }

    suspend fun update(deviceKey: String, name: String?, category: DeviceKind?, critical: Boolean, monitored: Boolean, userUrl: String?, notes: String?): Boolean {
        val r = registry.registry(deviceKey) ?: return false
        val d = devices.device(deviceKey)
        val savedName = if (name == null) r.displayName ?: d?.userName else name.trim().ifBlank { null }
        val savedCategory = category?.name ?: r.category ?: d?.userKind
        val savedNotes = if (notes == null) r.notes ?: d?.userNote else notes.trim().ifBlank { null }
        val updated = r.copy(displayName = savedName, category = savedCategory, critical = critical, monitored = monitored, userUrl = AccessOptions.sanitizeUrl(userUrl), notes = savedNotes)
        registry.upsert(updated)
        if (devices.setUserFields(deviceKey, savedName, savedCategory, savedNotes, System.currentTimeMillis()) == 0) {
            registry.upsert(r) // revert the registry row; never report success for a missing device
            return false
        }
        return true
    }

    suspend fun unregister(deviceKey: String): Boolean {
        val existed = registry.registry(deviceKey) != null
        if (!existed) return false
        registry.unregister(deviceKey)
        registry.clearPresence(deviceKey)
        return true
    }

    /** وسائل الوصول الفعلية: منافذ شوهدت مفتوحة + رابط المستخدم. */
    suspend fun accessOptions(deviceKey: String): List<Endpoint> {
        val d = devices.device(deviceKey) ?: return emptyList()
        val r = registry.registry(deviceKey)
        val facts = (r?.mgmtPorts?.split(",")?.mapNotNull { it.toIntOrNull() }.orEmpty().map { Fact(Field.SERVICES, "tcp-open=$it", FactStatus.DIRECT, EvSource.HTTP) }) +
            devices.evidenceOf(deviceKey).mapNotNull { e -> e.value?.takeIf { it.startsWith("tcp-open=") }?.let { Fact(Field.SERVICES, it, FactStatus.DIRECT, EvSource.HTTP) } }
        return AccessOptions.from(d.primaryIp, facts, r?.userUrl)
    }

    /** إعادة فحص منافذ الإدارة الآن (يدوي) وتحديث قناة الفحص النشط. */
    suspend fun refreshAccess(deviceKey: String): List<Endpoint> {
        val d = devices.device(deviceKey) ?: return emptyList()
        val r = registry.registry(deviceKey)
        if (r != null) registry.upsert(r.copy(mgmtPorts = discoverPorts(d).joinToString(",")))
        return accessOptions(deviceKey)
    }

    suspend fun suggestions(routerId: String, now: Long = System.currentTimeMillis()): List<AdoptionCandidate> {
        val reg = registry.registeredOf(routerId).map { it.deviceKey }.toSet()
        val s = AdoptionSettings(autoRegister = autoRegister)
        return devices.devicesOf(routerId).filter { it.deviceKey !in reg && it.presence == "PRESENT" && !settings.current.isExcluded(it.mac) }.mapNotNull { d ->
            val kind = kindOf(d.userKind) ?: kindOf(d.kind) ?: return@mapNotNull null
            val level = if (d.userKind != null) Level.CONFIRMED else lvl(d.kindLevel)
            val mc = runCatching { MacClass.valueOf(d.macClass) }.getOrDefault(MacClass.INVALID)
            // firstSeen وحده لا يثبت الاستقرار: قد يكون الجهاز غاب ثم عاد مع بقاء تاريخ السجل.
            // نطلب مشاهدتين تفصل بينهما مدة السياسة، وألا توجد عودة مسجلة بعد اختفاء.
            val observedSpan = (d.lastSeen - d.firstSeen).coerceAtLeast(0L)
            val stableMs = if (observedSpan >= s.minStableMs &&
                !devices.hasReappearedSince(d.deviceKey, d.firstSeen)
            ) observedSpan else 0L
            val dec = AdoptionPolicy.decide(false, kind, level, mc, d.hasConflict, stableMs, s)
            if (dec == AdoptionDecision.NOT_ELIGIBLE) null else AdoptionCandidate(d, kind, dec)
        }
    }

    /** يسجّل تلقائياً ما قرّرت السياسة أنه AUTO (إن كان التسجيل التلقائي مفعّلاً). يعيد عدد المسجَّل. */
    suspend fun autoAdopt(routerId: String): Int {
        if (!autoRegister) return 0
        var n = 0
        for (c in suggestions(routerId)) if (c.decision == AdoptionDecision.AUTO && register(c.device.deviceKey, category = null, auto = true)) n++
        return n
    }
}