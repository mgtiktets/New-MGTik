package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.SwitchEventEntity
import ps.mgtik.hotspot.data.local.entity.SwitchMacEntity
import ps.mgtik.hotspot.data.local.entity.SwitchPortDocEntity
import ps.mgtik.hotspot.data.local.entity.SwitchPortDocHistoryEntity

@Dao
interface SwitchDao {
    @Query("SELECT * FROM sw_port_doc WHERE router_key = :routerKey ORDER BY port")
    fun docs(routerKey: String): Flow<List<SwitchPortDocEntity>>

    @Query("SELECT * FROM sw_port_doc WHERE router_key = :routerKey AND port = :port")
    suspend fun doc(routerKey: String, port: String): SwitchPortDocEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDoc(doc: SwitchPortDocEntity)

    @Insert
    suspend fun addDocHistory(entry: SwitchPortDocHistoryEntity)

    @Query("SELECT * FROM sw_port_doc_history WHERE router_key = :routerKey ORDER BY at DESC LIMIT 300")
    fun docHistory(routerKey: String): Flow<List<SwitchPortDocHistoryEntity>>

    @Transaction
    suspend fun saveDoc(doc: SwitchPortDocEntity, history: SwitchPortDocHistoryEntity) {
        putDoc(doc)
        addDocHistory(history)
    }

    @Query("UPDATE OR IGNORE sw_port_doc SET router_key = :to WHERE router_key = :from")
    suspend fun moveDocs(from: String, to: String)

    @Query("UPDATE sw_port_doc_history SET router_key = :to WHERE router_key = :from")
    suspend fun moveDocHistory(from: String, to: String)

    @Query("SELECT * FROM sw_event WHERE router_key = :routerKey ORDER BY at DESC, id DESC LIMIT 300")
    fun events(routerKey: String): Flow<List<SwitchEventEntity>>

    @Query("SELECT COUNT(*) FROM sw_event WHERE router_key = :routerKey AND code = :code AND subject = :subject AND detail = :detail AND at >= :since")
    suspend fun countSame(routerKey: String, code: String, subject: String, detail: String, since: Long): Int

    @Query("SELECT COUNT(*) FROM sw_event WHERE router_key = :routerKey AND code = :code AND subject = :subject AND at >= :since")
    suspend fun countRecent(routerKey: String, code: String, subject: String, since: Long): Int

    @Insert
    suspend fun addEvent(event: SwitchEventEntity)

    @Query("DELETE FROM sw_event WHERE at < :before")
    suspend fun pruneEvents(before: Long)

    @Query("SELECT * FROM sw_mac WHERE router_key = :routerKey")
    suspend fun macs(routerKey: String): List<SwitchMacEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMacs(macs: List<SwitchMacEntity>)

    @Query("DELETE FROM sw_mac WHERE last_seen < :before")
    suspend fun pruneMacs(before: Long)
}
