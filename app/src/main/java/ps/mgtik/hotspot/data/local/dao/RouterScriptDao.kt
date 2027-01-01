package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.RouterScriptEntity
import ps.mgtik.hotspot.data.local.entity.RouterScriptHistoryEntity

@Dao
interface RouterScriptDao {
    @Query("SELECT * FROM router_script")
    fun observe(): Flow<List<RouterScriptEntity>>

    @Query("SELECT * FROM router_script WHERE router_key = :routerKey OR router_key = ''")
    suspend fun forRouter(routerKey: String): List<RouterScriptEntity>

    @Query("SELECT * FROM router_script WHERE local_id = :localId")
    suspend fun byId(localId: String): RouterScriptEntity?

    @Upsert
    suspend fun upsert(rows: List<RouterScriptEntity>)

    @Insert
    suspend fun addHistory(rows: List<RouterScriptHistoryEntity>)

    @Query("SELECT * FROM router_script_history WHERE local_id = :localId ORDER BY at DESC, id DESC LIMIT 50")
    fun history(localId: String): Flow<List<RouterScriptHistoryEntity>>

    @Query("DELETE FROM router_script WHERE local_id = :localId")
    suspend fun deleteScript(localId: String)

    @Query("DELETE FROM router_script_history WHERE local_id = :localId")
    suspend fun deleteHistory(localId: String)

    @Transaction
    suspend fun save(rows: List<RouterScriptEntity>, history: List<RouterScriptHistoryEntity>) {
        upsert(rows)
        addHistory(history)
    }

    @Transaction
    suspend fun delete(localId: String) {
        deleteHistory(localId)
        deleteScript(localId)
    }
}
