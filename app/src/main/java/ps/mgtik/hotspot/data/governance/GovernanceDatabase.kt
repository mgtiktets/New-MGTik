package ps.mgtik.hotspot.data.governance

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction

@Entity(tableName = "snapshot", indices = [Index("routerId", "takenAtMs")])
data class SnapshotEntity(
    @PrimaryKey val id: String,
    val routerId: String,
    val rosVersion: String,
    val takenAtMs: Long,
    val reason: String,
    val completeness: String,
    /** معرّفات الأقسام المطلوبة مفصولة بفاصلة. */
    val requested: String,
    val name: String?,
    val note: String?
)

@Entity(
    tableName = "snapshot_section",
    primaryKeys = ["snapshotId", "sectionId"],
    foreignKeys = [ForeignKey(entity = SnapshotEntity::class, parentColumns = ["id"], childColumns = ["snapshotId"], onDelete = ForeignKey.CASCADE)]
)
data class SnapshotSectionEntity(
    val snapshotId: String,
    val sectionId: String,
    val status: String,
    val error: String?,
    val payload: ByteArray
)

@Dao
interface SnapshotDao {
    @Insert suspend fun insertSnapshot(snapshot: SnapshotEntity)
    @Insert suspend fun insertSections(sections: List<SnapshotSectionEntity>)

    @Transaction
    suspend fun insert(snapshot: SnapshotEntity, sections: List<SnapshotSectionEntity>) {
        insertSnapshot(snapshot)
        insertSections(sections)
    }

    @Query("SELECT * FROM snapshot WHERE routerId = :routerId ORDER BY takenAtMs DESC")
    suspend fun list(routerId: String): List<SnapshotEntity>

    @Query("SELECT * FROM snapshot ORDER BY takenAtMs DESC")
    suspend fun all(): List<SnapshotEntity>

    @Query("SELECT * FROM snapshot WHERE id = :id")
    suspend fun byId(id: String): SnapshotEntity?

    @Query("SELECT * FROM snapshot_section WHERE snapshotId = :id")
    suspend fun sections(id: String): List<SnapshotSectionEntity>

    @Query("UPDATE snapshot SET name = :name, note = :note WHERE id = :id")
    suspend fun annotate(id: String, name: String?, note: String?)

    @Query("DELETE FROM snapshot WHERE id = :id")
    suspend fun delete(id: String)
}

/** سجل دائم: لا fallbackToDestructiveMigration؛ أي تغيير مخطط يحتاج ترحيلاً صريحاً. */
@Database(entities = [SnapshotEntity::class, SnapshotSectionEntity::class, ReportEntity::class, ChangeEntity::class], version = 3, exportSchema = true)
abstract class MgtikGovernanceDatabase : RoomDatabase() {
    abstract fun snapshots(): SnapshotDao
    abstract fun reports(): ReportDao
    abstract fun changes(): ChangeDao
}
