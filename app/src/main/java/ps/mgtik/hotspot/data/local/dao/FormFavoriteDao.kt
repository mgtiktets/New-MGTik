package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.FormFavoriteEntity

@Dao
interface FormFavoriteDao {
    @Query("SELECT * FROM form_favorites ORDER BY name")
    fun observe(): Flow<List<FormFavoriteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(item: FormFavoriteEntity)

    @Query("DELETE FROM form_favorites WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE form_favorites SET is_default = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setDefault(id: String?)
}
