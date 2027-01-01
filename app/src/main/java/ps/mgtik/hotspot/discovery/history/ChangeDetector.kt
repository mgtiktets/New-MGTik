package ps.mgtik.hotspot.discovery.history

import ps.mgtik.hotspot.discovery.core.MergedDevice
import ps.mgtik.hotspot.discovery.id.IdentityAssessment
import ps.mgtik.hotspot.discovery.id.Level

enum class Presence { PRESENT, DISAPPEARED }
enum class EventType { FIRST_SEEN, IP_CHANGED, DISAPPEARED, REAPPEARED, IDENTITY_CHANGED, CONFLICT_DETECTED }

data class StoredIdentity(
    val vendor: String?, val vendorLevel: Level, val model: String?, val modelLevel: Level,
    val kind: String?, val kindLevel: Level, val hasConflict: Boolean
) {
    companion object {
        fun of(a: IdentityAssessment) = StoredIdentity(a.vendor.value, a.vendor.level, a.model.value, a.model.level, a.kind.value, a.kind.level, a.hasConflict)
    }
}

/** الحالة المحفوظة لجهاز بين الجولات (الجزء «الحالي/الهوية» فقط؛ الأدلة والأحداث تُحفظ منفصلة). */
data class StoredDevice(
    val key: String,
    val primaryIp: String?,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val missingCount: Int,
    val presence: Presence,
    val identity: StoredIdentity?
)

data class DeviceEvent(val key: String, val type: EventType, val from: String?, val to: String?, val at: Long, val field: String? = null)
data class Detection(val devices: List<StoredDevice>, val events: List<DeviceEvent>)

/**
 * يقارن اللقطة الجديدة بالمحفوظة ويُنتج **التغيّرات الفعلية فقط** (لا سجل لكل قراءة دورية):
 *  - الاختفاء لا يُحتسب إلا في لقطة **مكتملة** (كل المصادر نجحت والراوتر متصل)، وبعد [missThreshold] لقطات متتالية؛
 *    لقطة ناقصة/انقطاع الراوتر لا تُسقط أحداً ولا تُعدّ الأجهزة مختفية.
 *  - التغيّر في الهوية لا يُسجَّل إلا بين قيمتين غير فارغتين بثقة ≥ MEDIUM (منعاً للتذبذب مع الأدلة الضعيفة).
 *  - أجهزة راوتر آخر (بادئة المفتاح) تُتجاهل تماماً ولا تُدمج.
 */
object ChangeDetector {
    fun detect(
        routerId: String,
        previous: Collection<StoredDevice>,
        current: List<MergedDevice>,
        snapshotComplete: Boolean,
        now: Long,
        missThreshold: Int = 2
    ): Detection {
        val prefix = "$routerId|"
        val prev = previous.filter { it.key.startsWith(prefix) }.associateBy { it.key }
        val events = ArrayList<DeviceEvent>(); val out = LinkedHashMap<String, StoredDevice>()
        val seen = HashSet<String>()
        for (d in current) {
            if (!d.key.startsWith(prefix)) continue
            seen += d.key
            val p = prev[d.key]
            if (p == null) {
                events += DeviceEvent(d.key, EventType.FIRST_SEEN, null, d.primaryIp, now)
                out[d.key] = StoredDevice(d.key, d.primaryIp, now, now, 0, Presence.PRESENT, null)
                continue
            }
            if (p.presence == Presence.DISAPPEARED) events += DeviceEvent(d.key, EventType.REAPPEARED, null, d.primaryIp, now)
            if (p.primaryIp != null && d.primaryIp != null && p.primaryIp != d.primaryIp) events += DeviceEvent(d.key, EventType.IP_CHANGED, p.primaryIp, d.primaryIp, now)
            out[d.key] = p.copy(primaryIp = d.primaryIp ?: p.primaryIp, lastSeenAt = now, missingCount = 0, presence = Presence.PRESENT)
        }
        for ((k, p) in prev) {
            if (k in seen) continue
            if (!snapshotComplete) { out[k] = p; continue }          // لقطة ناقصة: لا استنتاج
            if (p.presence == Presence.DISAPPEARED) { out[k] = p; continue }
            val miss = p.missingCount + 1
            if (miss >= missThreshold) {
                events += DeviceEvent(k, EventType.DISAPPEARED, p.primaryIp, null, now)
                out[k] = p.copy(missingCount = miss, presence = Presence.DISAPPEARED)
            } else out[k] = p.copy(missingCount = miss)
        }
        return Detection(out.values.toList(), events)
    }

    /** يطبّق نتيجة تعريف جديدة على سجل جهاز ويُنتج أحداث تغيّر الهوية/التعارض. */
    fun applyIdentity(device: StoredDevice, a: IdentityAssessment, now: Long): Pair<StoredDevice, List<DeviceEvent>> {
        val new = StoredIdentity.of(a); val old = device.identity
        val ev = ArrayList<DeviceEvent>()
        if (old != null) {
            fun chg(field: String, o: String?, ol: Level, n: String?, nl: Level) {
                if (o != null && n != null && !o.equals(n, true) && ol.rank >= Level.MEDIUM.rank && nl.rank >= Level.MEDIUM.rank) ev += DeviceEvent(device.key, EventType.IDENTITY_CHANGED, o, n, now, field)
            }
            chg("vendor", old.vendor, old.vendorLevel, new.vendor, new.vendorLevel)
            chg("model", old.model, old.modelLevel, new.model, new.modelLevel)
            chg("kind", old.kind, old.kindLevel, new.kind, new.kindLevel)
            if (new.hasConflict && !old.hasConflict) ev += DeviceEvent(device.key, EventType.CONFLICT_DETECTED, null, null, now)
        }
        return device.copy(identity = new) to ev
    }
}
