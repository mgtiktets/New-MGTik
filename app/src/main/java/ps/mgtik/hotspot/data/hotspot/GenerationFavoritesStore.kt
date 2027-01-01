package ps.mgtik.hotspot.data.hotspot

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.domain.generation.GenerationFavorite
import ps.mgtik.hotspot.domain.generation.GenerationFavoriteCodec
import ps.mgtik.hotspot.domain.generation.GenerationFavorites
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner
import javax.inject.Inject
import javax.inject.Singleton

/**
 * مفضلات توليد Hotspot: SharedPreferences خاصة بالتطبيق (تبقى بعد إغلاقه) وبلا Firestore.
 * قد تتضمن كلمة مرور ثابتة اختارها المستخدم؛ تبقى في تخزين التطبيق الخاص ولا تُرفع إلى أي مكان.
 */
@Singleton
class GenerationFavoritesStore internal constructor(private val prefs: SharedPreferences?) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    private var memory: List<GenerationFavorite>? = null

    @Synchronized fun list(): List<GenerationFavorite> =
        memory ?: GenerationFavoriteCodec.decode(prefs?.getString(KEY, null)).also { memory = it }

    @Synchronized fun upsert(name: String, options: HotspotGenerationPlanner.Options, nowMs: Long, id: String? = null): List<GenerationFavorite> =
        persist(GenerationFavorites.upsert(list(), name, options, nowMs, id))

    @Synchronized fun delete(id: String): List<GenerationFavorite> = persist(list().filterNot { it.id == id })

    private fun persist(next: List<GenerationFavorite>): List<GenerationFavorite> {
        memory = next
        prefs?.edit()?.putString(KEY, GenerationFavoriteCodec.encode(next))?.apply()
        return next
    }

    private companion object {
        const val FILE = "hotspot_generation_favorites"
        const val KEY = "favorites_v1"
    }
}
