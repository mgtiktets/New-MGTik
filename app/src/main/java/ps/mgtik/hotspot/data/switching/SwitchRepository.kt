package ps.mgtik.hotspot.data.switching

import ps.mgtik.hotspot.domain.switching.Confidence
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsRecorder
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.data.local.dao.SwitchDao
import ps.mgtik.hotspot.data.local.entity.SwitchEventEntity
import ps.mgtik.hotspot.data.local.entity.SwitchMacEntity
import ps.mgtik.hotspot.data.local.entity.SwitchPortDocEntity
import ps.mgtik.hotspot.data.local.entity.SwitchPortDocHistoryEntity
import ps.mgtik.hotspot.domain.switching.AlertCode
import ps.mgtik.hotspot.domain.switching.MacEntry
import ps.mgtik.hotspot.domain.switching.PortDoc
import ps.mgtik.hotspot.domain.switching.SwitchAlert
import javax.inject.Inject
import javax.inject.Singleton

/** توثيق المنافذ وسجل الأحداث ومواضع MAC. لا يتصل بالراوتر. */
@Singleton
class SwitchRepository @Inject constructor(
    private val dao: SwitchDao,
    private val ops: OpsRecorder,
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences("switch_manager", Context.MODE_PRIVATE)

    /** آخر مفتاح معروف لهذا العنوان، ليبقى التوثيق متاحاً دون اتصال. */
    fun cachedKey(host: String): String = prefs.getString("key|$host", null) ?: "host:$host"

    /** يثبّت المفتاح على الرقم التسلسلي، وينقل ما وُثّق قبل معرفته. */
    suspend fun resolveKey(host: String, serial: String?): String {
        if (serial.isNullOrBlank()) return cachedKey(host)
        val provisional = "host:$host"
        if (cachedKey(host) == provisional) {
            dao.moveDocs(provisional, serial)
            dao.moveDocHistory(provisional, serial)
        }
        prefs.edit().putString("key|$host", serial).apply()
        return serial
    }

    fun docs(key: String): Flow<Map<String, PortDoc>> = dao.docs(key).map { list -> list.associate { it.port to it.toDomain() } }
    fun docHistory(key: String): Flow<List<SwitchPortDocHistoryEntity>> = dao.docHistory(key)
    fun events(key: String): Flow<List<SwitchEventEntity>> = dao.events(key)

    /** سجل تعديلات التطبيق على الراوتر: مصدر التغيير وقبله وبعده ونتيجته. لا يُدمج المتكرر. */
    suspend fun logChange(key: String, code: String, port: String, detail: String, now: Long) {
        dao.addEvent(SwitchEventEntity(routerKey = key, at = now, code = code, confidence = "INFO", subject = port, detail = detail))
        ops.record(opsEvent(now, "switching.change", OpsSeverity.INFO, "$code $port $detail"))
    }

    suspend fun save(key: String, doc: PortDoc, now: Long) {
        val clean = doc.trimmed()
        val changes = clean.changesFrom(dao.doc(key, clean.port)?.toDomain())
        if (changes.isEmpty()) return
        dao.saveDoc(clean.toEntity(key, now), SwitchPortDocHistoryEntity(routerKey = key, port = clean.port, at = now, changes = changes))
    }

    /** مفتاح MAC (كما في [MacEntry.key]) ← آخر منفذ. فارغة = أول قراءة لهذا الراوتر. */
    suspend fun knownMacs(key: String): Map<String, String> =
        dao.macs(key).associate { "${it.bridge.ifEmpty { null }}|${it.vid.takeIf { v -> v >= 0 }}|${it.mac}" to it.port }

    suspend fun record(key: String, macs: List<MacEntry>, events: List<SwitchAlert>, now: Long) {
        for (e in events) {
            // زيادة الأخطاء تتكرر كل دورة ما دامت مستمرة: سطر واحد لكل نافذة
            val since = now - DEDUPE_MS
            val seen = if (e.code == AlertCode.ERRORS_RISING) dao.countRecent(key, e.code.name, e.subject, since)
            else dao.countSame(key, e.code.name, e.subject, e.detail, since)
            if (seen == 0) {
                dao.addEvent(SwitchEventEntity(routerKey = key, at = now, code = e.code.name, confidence = e.confidence.name, subject = e.subject, detail = e.detail))
                // ما أعلنه الراوتر نفسه فقط؛ المؤشرات المشتبه بها تبقى في سجل السويتش
                if (e.confidence == Confidence.CONFIRMED) ops.record(opsEvent(now, "switching.alert", OpsSeverity.WARN, "${e.code.name} ${e.subject}"))
            }
        }
        if (macs.isNotEmpty()) {
            val first = dao.macs(key).associate { Triple(it.bridge, it.vid, it.mac) to it.firstSeen }
            dao.putMacs(macs.map { m ->
                val bridge = m.bridge.orEmpty()
                val vid = m.vid ?: -1
                SwitchMacEntity(key, bridge, vid, m.mac, m.port, m.name.orEmpty(), m.ip.orEmpty(), first[Triple(bridge, vid, m.mac)] ?: now, now)
            })
        }
        dao.pruneEvents(now - EVENT_RETENTION_MS)
        dao.pruneMacs(now - MAC_RETENTION_MS)
    }

    private fun opsEvent(at: Long, operation: String, severity: OpsSeverity, message: String) = OpsEvent(
        timestampMs = at, source = OpsSource.ROUTEROS, kind = OpsKind.EVENT, severity = severity,
        operation = operation, module = "switching", errorMessage = message
    )

    private fun SwitchPortDocEntity.toDomain() =
        PortDoc(port, label, location, deviceName, deviceType, mac, ip, vlan, cable, notes, lastMaintenance, updatedAt)

    private fun PortDoc.toEntity(key: String, now: Long) =
        SwitchPortDocEntity(key, port, label, location, deviceName, deviceType, mac, ip, vlan, cable, notes, lastMaintenance, now)

    private companion object {
        const val DAY_MS = 86_400_000L
        const val DEDUPE_MS = 10 * 60_000L
        const val EVENT_RETENTION_MS = 30 * DAY_MS
        const val MAC_RETENTION_MS = 90 * DAY_MS
    }
}
