package ps.mgtik.hotspot.data.quality

import android.content.Context
import androidx.room.*
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Entity(tableName = "quality_sample", primaryKeys = ["router", "at"])
data class QualitySample(
    val router: String, val at: Long, val latency: Double?, val jitter: Double?, val loss: Int?,
    val rxKbps: Long?, val txKbps: Long?, val cpu: Int?
)

/** صف واحد لكل نوع مشكلة ووقت بدايتها؛ الحالة: NEW, FOLLOWING, IGNORED, RESOLVED. */
@Entity(tableName = "quality_alert", primaryKeys = ["router", "type", "startedAt"])
data class QualityAlert(
    val router: String, val type: String, val startedAt: Long, val endedAt: Long?,
    val status: String, val title: String, val detail: String
)

@Dao
interface QualityDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun add(sample: QualitySample)
    @Query("SELECT * FROM quality_sample WHERE router = :router AND at >= :from ORDER BY at") suspend fun samples(router: String, from: Long): List<QualitySample>
    @Query("DELETE FROM quality_sample WHERE at < :before") suspend fun prune(before: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(alert: QualityAlert)
    @Query("SELECT * FROM quality_alert WHERE router = :router ORDER BY startedAt DESC LIMIT 50") suspend fun alerts(router: String): List<QualityAlert>
}

@Database(entities = [QualitySample::class, QualityAlert::class], version = 1, exportSchema = false)
abstract class QualityDatabase : RoomDatabase() {
    abstract fun dao(): QualityDao
}

@Module
@InstallIn(SingletonComponent::class)
object QualityModule {
    @Provides @Singleton fun database(@ApplicationContext context: Context): QualityDatabase =
        Room.databaseBuilder(context, QualityDatabase::class.java, "mgtik_quality.db").build()

    @Provides fun dao(database: QualityDatabase): QualityDao = database.dao()
}
