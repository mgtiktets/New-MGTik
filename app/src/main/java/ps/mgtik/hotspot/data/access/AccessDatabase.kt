package ps.mgtik.hotspot.data.access

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "dac_device")
data class DacDeviceEntity(
    @PrimaryKey val mac: String,
    /** اسم يعطيه المشغل؛ وجوده يجعل الجهاز «معروفاً». */
    val alias: String?,
    val name: String?,
    val ip: String?,
    val username: String?,
    val userSource: String?,
    val firstSeenMs: Long,
    val lastSeenMs: Long
)

/** المطلوب من المشغل؛ الحالة الفعلية تُقرأ من قواعد الراوتر. */
@Entity(tableName = "dac_block")
data class DacBlockEntity(
    @PrimaryKey val deviceKey: String,
    val mac: String?,
    val ip: String?,
    val type: String,
    val services: String,
    val reason: String,
    val note: String,
    val origin: String,
    val createdAtMs: Long,
    val expires: Long
)

@Entity(tableName = "dac_log", indices = [Index("atMs")])
data class DacLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val atMs: Long,
    val kind: String,
    val deviceKey: String,
    val type: String,
    val reason: String
)

@Dao
interface DacDao {
    @Query("SELECT * FROM dac_device") fun devices(): Flow<List<DacDeviceEntity>>
    @Query("SELECT * FROM dac_device WHERE mac = :mac") suspend fun device(mac: String): DacDeviceEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveDevice(device: DacDeviceEntity)

    @Query("SELECT * FROM dac_block ORDER BY createdAtMs DESC") fun blocks(): Flow<List<DacBlockEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveBlock(block: DacBlockEntity)
    @Query("DELETE FROM dac_block WHERE deviceKey = :key") suspend fun deleteBlock(key: String)

    @Query("SELECT * FROM dac_log ORDER BY atMs DESC, id DESC LIMIT 300") fun log(): Flow<List<DacLogEntity>>
    @Insert suspend fun insertLog(entry: DacLogEntity)
}

@Database(entities = [DacDeviceEntity::class, DacBlockEntity::class, DacLogEntity::class], version = 1, exportSchema = false)
abstract class MgtikAccessDatabase : RoomDatabase() {
    abstract fun dao(): DacDao

    companion object {
        fun create(context: Context): MgtikAccessDatabase =
            Room.databaseBuilder(context.applicationContext, MgtikAccessDatabase::class.java, "mgtik_access.db").build()
    }
}
