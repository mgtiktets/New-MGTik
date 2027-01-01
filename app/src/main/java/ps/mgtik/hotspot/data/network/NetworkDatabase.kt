package ps.mgtik.hotspot.data.network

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

@Entity(tableName = "net_event", indices = [Index("host", "atMs")])
data class NetEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val host: String,
    val atMs: Long,
    val kind: String,
    val subject: String,
    val state: String?,
    /** عدد الأخطاء/الومضات، أو مدة الانقطاع بالثواني عند التعافي. */
    val value: Long
)

@Entity(tableName = "net_device", primaryKeys = ["host", "mac"])
data class NetDeviceEntity(val host: String, val mac: String, val ip: String?, val name: String?, val firstSeenMs: Long, val lastSeenMs: Long)

@Dao
interface NetworkDao {
    @Insert suspend fun addEvents(events: List<NetEventEntity>)

    @Query("SELECT * FROM net_event WHERE host = :host ORDER BY atMs DESC LIMIT 300")
    fun events(host: String): Flow<List<NetEventEntity>>

    @Query("DELETE FROM net_event WHERE atMs < :before")
    suspend fun prune(before: Long)

    @Query("SELECT * FROM net_device WHERE host = :host")
    suspend fun devices(host: String): List<NetDeviceEntity>

    @Query("SELECT * FROM net_device WHERE host = :host")
    fun deviceFlow(host: String): Flow<List<NetDeviceEntity>>

    @Query("DELETE FROM net_device WHERE host = :host AND mac = :mac")
    suspend fun forgetDevice(host: String, mac: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveDevices(devices: List<NetDeviceEntity>)
}

/** سجل تشغيلي محلي منفصل (مثل قاعدة مركز العمليات): لا يمس القاعدة الدائمة ولا يُرفع للسحابة. */
@Database(entities = [NetEventEntity::class, NetDeviceEntity::class], version = 1, exportSchema = false)
abstract class MgtikNetworkDatabase : RoomDatabase() {
    abstract fun dao(): NetworkDao

    companion object {
        fun create(context: Context): MgtikNetworkDatabase =
            Room.databaseBuilder(context.applicationContext, MgtikNetworkDatabase::class.java, "mgtik_network.db").build()
    }
}
