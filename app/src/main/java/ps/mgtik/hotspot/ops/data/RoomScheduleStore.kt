package ps.mgtik.hotspot.ops.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.ops.core.OpsRedactor
import ps.mgtik.hotspot.ops.terminal.OutputText
import ps.mgtik.hotspot.ops.terminal.ScheduleItem
import ps.mgtik.hotspot.ops.terminal.ScheduleRules
import ps.mgtik.hotspot.ops.terminal.ScheduleStore

class RoomScheduleStore(private val dao: TerminalScheduleDao, private val clock: () -> Long = System::currentTimeMillis) : ScheduleStore {
    override val schedules: Flow<List<ScheduleItem>> = dao.observeAll().map { l -> l.map { it.toItem() } }
    override suspend fun all(): List<ScheduleItem> = dao.all().map { it.toItem() }

    override suspend fun create(title: String, body: String, intervalMin: Int): Long =
        dao.insert(TerminalScheduleEntity(title = title.trim().take(ScheduleRules.MAX_TITLE), body = body.trim(), intervalMin = intervalMin, enabled = true, createdAt = clock()))

    override suspend fun setEnabled(id: Long, enabled: Boolean) = dao.setEnabled(id, enabled)
    override suspend fun delete(id: Long) = dao.delete(id)

    /** النتيجة والرسالة تُنقّيان من الأسرار وتُقتطعان قبل الحفظ (كسجل Terminal). */
    override suspend fun recordRun(id: Long, atMs: Long, status: String, message: String?, output: String?) =
        dao.recordRun(id, atMs, status, message?.let { OpsRedactor.redact(it) }?.take(MAX_MESSAGE), output?.takeIf { it.isNotEmpty() }?.let { OutputText.clip(OpsRedactor.redact(it)).first })

    override suspend fun recordUnreachable(id: Long, message: String?) = dao.recordUnreachable(id, message?.take(MAX_MESSAGE))
    override suspend fun disable(id: Long, reason: String) = dao.disable(id, reason)

    private fun TerminalScheduleEntity.toItem() = ScheduleItem(id, title, body, intervalMin, enabled, createdAt, lastRunAt, lastStatus, lastMessage, lastOutput, disabledReason)

    private companion object { const val MAX_MESSAGE = 1000 }
}
