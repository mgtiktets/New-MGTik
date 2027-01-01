package ps.mgtik.hotspot.data.governance

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ps.mgtik.hotspot.domain.governance.maintenance.MaintenanceReport
import ps.mgtik.hotspot.domain.governance.maintenance.ReportItem

@Entity(tableName = "maintenance_report")
data class ReportEntity(
    @PrimaryKey val id: String,
    val routerId: String,
    val takenAtMs: Long,
    val payload: ByteArray
)

@Dao
interface ReportDao {
    @Insert suspend fun insert(report: ReportEntity)

    @Query("SELECT * FROM maintenance_report WHERE routerId = :routerId ORDER BY takenAtMs DESC LIMIT 1")
    suspend fun latest(routerId: String): ReportEntity?
}

val GOVERNANCE_MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `maintenance_report` (`id` TEXT NOT NULL, `routerId` TEXT NOT NULL, `takenAtMs` INTEGER NOT NULL, `payload` BLOB NOT NULL, PRIMARY KEY(`id`))")
    }
}

object ReportCodec {
    fun encode(r: MaintenanceReport): ByteArray = buildJsonObject {
        put("t", JsonPrimitive(r.takenAtMs))
        r.snapshotAtMs?.let { put("s", JsonPrimitive(it)) }
        put("i", JsonArray(r.items.map { item ->
            JsonArray(listOf(item.rule, item.key, item.title, item.detail).map(::JsonPrimitive))
        }))
        put("n", JsonArray(r.notEvaluated.map(::JsonPrimitive)))
    }.toString().toByteArray()

    fun decode(bytes: ByteArray): MaintenanceReport {
        val o = Json.parseToJsonElement(String(bytes)).jsonObject
        return MaintenanceReport(
            takenAtMs = o.getValue("t").jsonPrimitive.content.toLong(),
            snapshotAtMs = o["s"]?.jsonPrimitive?.content?.toLong(),
            items = o.getValue("i").jsonArray.map { row ->
                val v = row.jsonArray.map { it.jsonPrimitive.content }
                ReportItem(v[0], v[1], v[2], v[3])
            },
            notEvaluated = o.getValue("n").jsonArray.map { it.jsonPrimitive.content }
        )
    }
}
