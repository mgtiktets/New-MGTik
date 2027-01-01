package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.AdTemplateEntity

@Dao
abstract class AdTemplateDao {
    @Query("SELECT * FROM ad_template ORDER BY created_at ASC")
    abstract fun observe(): Flow<List<AdTemplateEntity>>

    @Query("SELECT * FROM ad_template WHERE template_id = :id LIMIT 1")
    abstract suspend fun find(id: String): AdTemplateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(e: AdTemplateEntity)

    @Query("DELETE FROM ad_template WHERE template_id = :id")
    abstract suspend fun delete(id: String)
}
