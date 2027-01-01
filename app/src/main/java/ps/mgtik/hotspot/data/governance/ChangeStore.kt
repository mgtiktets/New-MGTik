package ps.mgtik.hotspot.data.governance

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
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
import ps.mgtik.hotspot.domain.governance.change.ChangeKind
import ps.mgtik.hotspot.domain.governance.change.ChangeRequest
import ps.mgtik.hotspot.domain.governance.change.Dependency
import ps.mgtik.hotspot.domain.governance.change.ImpactReport
import ps.mgtik.hotspot.domain.governance.change.Link
import ps.mgtik.hotspot.domain.governance.change.RequestStatus
import ps.mgtik.hotspot.domain.governance.change.Risk
import ps.mgtik.hotspot.domain.governance.config.SectionId

@Entity(tableName = "change_request")
data class ChangeEntity(
    @PrimaryKey val id: String,
    val createdAtMs: Long,
    val payload: ByteArray
)

@Dao
interface ChangeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(request: ChangeEntity)

    @Query("SELECT * FROM change_request ORDER BY createdAtMs DESC LIMIT 200")
    suspend fun all(): List<ChangeEntity>
}

val GOVERNANCE_MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `change_request` (`id` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `payload` BLOB NOT NULL, PRIMARY KEY(`id`))")
    }
}

object ChangeCodec {
    private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

    fun encode(r: ChangeRequest): ByteArray = buildJsonObject {
        put("f", strings(listOf(r.id, r.routerId, r.createdAtMs.toString(), r.kind.name, r.section.name, r.key, r.label,
            r.before, r.after, r.reason, r.status.name, r.basedOnMs.toString(), r.impact.risk.name)))
        put("r", strings(r.impact.reasons))
        put("u", strings(r.impact.unknowns))
        put("d", JsonArray(r.impact.affected.map { strings(listOf(it.section.name, it.key, it.link.name, it.why)) }))
    }.toString().toByteArray()

    fun decode(bytes: ByteArray): ChangeRequest {
        val o = Json.parseToJsonElement(String(bytes)).jsonObject
        fun list(element: kotlinx.serialization.json.JsonElement) = element.jsonArray.map { it.jsonPrimitive.content }
        val f = list(o.getValue("f"))
        val affected = o.getValue("d").jsonArray.map { row ->
            val v = list(row)
            Dependency(SectionId.valueOf(v[0]), v[1], Link.valueOf(v[2]), v[3])
        }
        return ChangeRequest(
            f[0], f[1], f[2].toLong(), ChangeKind.valueOf(f[3]), SectionId.valueOf(f[4]), f[5], f[6], f[7], f[8], f[9],
            RequestStatus.valueOf(f[10]), f[11].toLong(),
            ImpactReport(Risk.valueOf(f[12]), list(o.getValue("r")), affected, list(o.getValue("u")))
        )
    }
}
