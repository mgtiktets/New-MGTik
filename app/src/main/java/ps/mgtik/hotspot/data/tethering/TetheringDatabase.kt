package ps.mgtik.hotspot.data.tethering

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tether_policy")
data class TetherPolicyEntity(
    @PrimaryKey val id: String,
    val name: String,
    val level: String,
    /** لمستوى المصدر فقط. */
    val source: String?,
    val action: String,
    val sortOrder: Int,
    val enabled: Boolean,
    val createdAtMs: Long,
    val expiresAtMs: Long?,
    val note: String
)

/** اسم مستخدم أو باقة حسب مستوى السياسة. */
@Entity(
    tableName = "tether_policy_target",
    primaryKeys = ["policyId", "source", "name"],
    foreignKeys = [ForeignKey(TetherPolicyEntity::class, ["id"], ["policyId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("policyId")]
)
data class TetherTargetEntity(val policyId: String, val source: String, val name: String)

@Entity(tableName = "tether_action_log", indices = [Index("atMs")])
data class TetherLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val atMs: Long,
    val kind: String,
    val policyName: String,
    val action: String,
    /** "|SOURCE:name|" لكل مستخدم مستهدف، لعرض سجل المستخدم. */
    val target: String = ""
)

/** حالة واحدة لكل مستخدم (المفتاح "SOURCE:name") فلا تتكرر التنبيهات. */
@Entity(tableName = "tether_alert", indices = [Index("detectedAtMs")])
data class TetherAlertEntity(
    @PrimaryKey val id: String,
    val source: String,
    val username: String,
    val ip: String,
    val profile: String?,
    val level: String,
    val indicators: String,
    val action: String,
    val detectedAtMs: Long,
    val handled: Boolean
)

data class PolicyWithTargets(
    @Embedded val policy: TetherPolicyEntity,
    @Relation(parentColumn = "id", entityColumn = "policyId") val targets: List<TetherTargetEntity>
)

@Dao
interface TetheringDao {
    @Transaction
    @Query("SELECT * FROM tether_policy ORDER BY sortOrder, createdAtMs DESC")
    fun policies(): Flow<List<PolicyWithTargets>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertPolicy(policy: TetherPolicyEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertTargets(targets: List<TetherTargetEntity>)
    @Insert suspend fun insertLog(entry: TetherLogEntity)

    @Query("DELETE FROM tether_policy WHERE id = :id") suspend fun deletePolicy(id: String)

    @Query("SELECT * FROM tether_alert ORDER BY handled, detectedAtMs DESC LIMIT 200")
    fun alerts(): Flow<List<TetherAlertEntity>>

    @Query("SELECT * FROM tether_alert WHERE id = :id") suspend fun alert(id: String): TetherAlertEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveAlert(alert: TetherAlertEntity)
    @Query("UPDATE tether_alert SET handled = 1 WHERE id = :id") suspend fun markHandled(id: String)

    @Query("SELECT * FROM tether_action_log ORDER BY atMs DESC, id DESC LIMIT 300")
    fun log(): Flow<List<TetherLogEntity>>

    /** الإدراج بـ REPLACE يحذف الأهداف القديمة بالتسلسل؛ والسجل في المعاملة نفسها. */
    @Transaction
    suspend fun save(policy: TetherPolicyEntity, targets: List<TetherTargetEntity>, log: TetherLogEntity) {
        insertPolicy(policy)
        insertTargets(targets)
        insertLog(log)
    }

    @Transaction
    suspend fun delete(id: String, log: TetherLogEntity) {
        deletePolicy(id)
        insertLog(log)
    }
}

@Database(entities = [TetherPolicyEntity::class, TetherTargetEntity::class, TetherLogEntity::class, TetherAlertEntity::class], version = 1, exportSchema = false)
abstract class MgtikTetheringDatabase : RoomDatabase() {
    abstract fun dao(): TetheringDao

    companion object {
        fun create(context: Context): MgtikTetheringDatabase =
            Room.databaseBuilder(context.applicationContext, MgtikTetheringDatabase::class.java, "mgtik_tethering.db").build()
    }
}
