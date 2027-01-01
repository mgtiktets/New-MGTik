package ps.mgtik.hotspot.data.routerbackup

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import ps.mgtik.hotspot.domain.routerbackup.RbOp
import ps.mgtik.hotspot.domain.routerbackup.RbOperation
import ps.mgtik.hotspot.domain.routerbackup.RbResult
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class RbEntry(val at: Long, val op: String, val file: String? = null, val ok: Boolean, val ms: Long, val err: String? = null)

/**
 * سجل عمليات نسخ الراوتر (آخر [KEEP] عملية). منفصل عمداً عن سجل User Manager (um_db_operation): نوعا النسخ لا يختلطان حتى في السجل.
 * SharedPreferences كبقية إعدادات هذه الوحدة؛ لا جدول Room جديد. لا يُكتب فيه أي سر.
 */
@Singleton
class RouterBackupLog @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("router_backup_log", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(RbEntry.serializer())
    private val _ops = MutableStateFlow(load())
    val operations: StateFlow<List<RbOperation>> = _ops.asStateFlow()

    @Synchronized
    fun record(op: RbOperation) {
        val entries = (listOf(op.toEntry()) + read()).take(KEEP)
        prefs.edit().putString(KEY, json.encodeToString(serializer, entries)).apply()
        _ops.value = entries.mapNotNull { it.toDomain() }
    }

    private fun read(): List<RbEntry> = try {
        json.decodeFromString(serializer, prefs.getString(KEY, null) ?: "[]")
    } catch (e: kotlinx.serialization.SerializationException) { emptyList() } catch (e: IllegalArgumentException) { emptyList() }

    private fun load() = read().mapNotNull { it.toDomain() }

    private fun RbOperation.toEntry() = RbEntry(startedAtMillis, op.name, fileName, result == RbResult.SUCCESS, durationMs, error?.take(300))
    private fun RbEntry.toDomain(): RbOperation? = runCatching {
        RbOperation(at, RbOp.valueOf(op), file, if (ok) RbResult.SUCCESS else RbResult.FAILED, ms, err)
    }.getOrNull()

    private companion object { const val KEY = "ops"; const val KEEP = 100 }
}
