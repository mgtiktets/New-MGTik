package ps.mgtik.hotspot.data.hotspot

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.domain.generation.GenerationFavorite
import ps.mgtik.hotspot.domain.generation.GenerationFavoriteCodec
import ps.mgtik.hotspot.domain.generation.GenerationRecents
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner
import javax.inject.Inject
import javax.inject.Singleton

/** آخر عمليات التوليد المنفَّذة (محلي، يعيد استعمال ترميز المفضلات). بلا Firestore وبلا كلمات مرور ثابتة. */
@Singleton
class GenerationRecentsStore internal constructor(private val prefs: SharedPreferences?) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    private var memory: List<GenerationFavorite>? = null

    @Synchronized fun list(): List<GenerationFavorite> =
        memory ?: GenerationFavoriteCodec.decode(prefs?.getString(KEY, null)).also { memory = it }

    @Synchronized fun record(options: HotspotGenerationPlanner.Options, nowMs: Long): List<GenerationFavorite> {
        val next = GenerationRecents.push(list(), options, nowMs)
        memory = next
        prefs?.edit()?.putString(KEY, GenerationFavoriteCodec.encode(next))?.apply()
        return next
    }

    private companion object {
        const val FILE = "hotspot_generation_recents"
        const val KEY = "recents_v1"
    }
}
