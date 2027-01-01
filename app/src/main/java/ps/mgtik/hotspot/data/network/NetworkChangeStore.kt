package ps.mgtik.hotspot.data.network

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.domain.network.NetworkChangeLog
import ps.mgtik.hotspot.domain.network.NetworkChangeLog.Entry
import ps.mgtik.hotspot.domain.network.NetworkChangeLog.Status
import ps.mgtik.hotspot.domain.network.NetworkChangeLog.Undo
import ps.mgtik.hotspot.domain.network.NetworkPlans
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsRecorder
import ps.mgtik.hotspot.ops.core.OpsRedactor
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** السجل المحلي الكامل لمركز خدمات الشبكة (ملف داخل التطبيق)، مع نسخة مختصرة لمركز العمليات. */
@Singleton
class NetworkChangeStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ops: OpsRecorder
) {
    private val file get() = File(context.filesDir, "net_services_changes.jsonl")
    private val sessionSteps = HashMap<Long, List<NetworkPlans.Step>>()
    private var lastId = 0L

    @Synchronized
    fun all(): List<Entry> {
        migrate()
        if (!file.exists()) return emptyList()
        return file.useLines { NetworkChangeLog.fold(it) }.map { e ->
            when {
                e.undo == Undo.SESSION && e.id in sessionSteps -> e.copy(steps = sessionSteps.getValue(e.id))
                e.undo == Undo.SESSION -> e.copy(undo = Undo.NONE,
                    message = e.message + " · التراجع كان متاحاً قبل إغلاق التطبيق فقط (يحوي سراً)")
                else -> e
            }
        }
    }

    @Synchronized
    fun nextId(): Long {
        lastId = maxOf(System.currentTimeMillis(), lastId + 1)
        return lastId
    }

    @Synchronized
    fun save(entry: Entry) {
        var e = entry.copy(lines = entry.lines.map(OpsRedactor::redact), message = OpsRedactor.redact(entry.message))
        if (e.undo == Undo.AVAILABLE && NetworkChangeLog.hasSecret(e.steps)) {
            sessionSteps[e.id] = e.steps
            e = e.copy(undo = Undo.SESSION)
        }
        file.appendText(NetworkChangeLog.encode(e) + "\n")
        if (e.status != Status.PENDING) record(e)
    }

    @Synchronized
    fun markUndone(id: Long) {
        val entry = all().firstOrNull { it.id == id } ?: return
        sessionSteps.remove(id)
        file.appendText(NetworkChangeLog.encode(entry.copy(undo = Undo.DONE, steps = emptyList())) + "\n")
    }

    private fun record(e: Entry) {
        val failed = e.status == Status.FAILED
        ops.record(OpsEvent(
            timestampMs = System.currentTimeMillis(), source = OpsSource.APP,
            kind = if (failed) OpsKind.ERROR else OpsKind.EVENT,
            severity = if (failed) OpsSeverity.ERROR else OpsSeverity.INFO,
            status = if (failed) OpsStatus.FAILED else OpsStatus.SUCCESS,
            operation = "network.services", module = "network", target = e.host,
            requestBody = e.lines.joinToString("\n"), errorMessage = "${e.title}: ${e.message}"
        ))
    }

    /** سجل الإصدار السابق (أسطر نصية في التفضيلات) يُنقل مرة واحدة. */
    private fun migrate() {
        val prefs = context.getSharedPreferences("net_services_log", Context.MODE_PRIVATE)
        val old = prefs.getString("log", "").orEmpty().lines().filter { it.isNotBlank() }
        if (old.isEmpty()) return
        val base = System.currentTimeMillis() - 1_000_000L
        old.asReversed().forEachIndexed { i, line ->
            file.appendText(NetworkChangeLog.encode(Entry(base + i, base, "", "", "", "سجل سابق",
                listOf(OpsRedactor.redact(line)), Status.INFO, "")) + "\n")
        }
        prefs.edit().remove("log").apply()
    }
}
