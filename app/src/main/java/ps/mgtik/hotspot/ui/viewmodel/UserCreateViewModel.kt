package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.data.local.dao.FormFavoriteDao
import ps.mgtik.hotspot.data.local.entity.FormFavoriteEntity
import ps.mgtik.hotspot.domain.generation.GenerationFavorite
import ps.mgtik.hotspot.domain.generation.GenerationFavoriteCodec
import ps.mgtik.hotspot.domain.generation.GenerationFavorites
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner
import javax.inject.Inject

/** مفضلات نموذج إنشاء المستخدم (Room، تعمل دون راوتر). */
@HiltViewModel
class UserCreateViewModel @Inject constructor(private val dao: FormFavoriteDao) : ViewModel() {

    /** null = لم تُقرأ بعد. */
    val favorites = dao.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun options(f: FormFavoriteEntity): HotspotGenerationPlanner.Options =
        GenerationFavoriteCodec.decode(f.payload).firstOrNull()?.options ?: HotspotGenerationPlanner.Options()

    /** [id] = تعديل المفضلة نفسها، وإلا تُستبدل ذات الاسم نفسه أو تُضاف. */
    fun save(name: String, id: String?, options: HotspotGenerationPlanner.Options, group: Boolean, limitIn: String, limitOut: String) {
        val clean = GenerationFavorites.normalizeName(name)
        if (clean.isEmpty()) return
        val old = favorites.value.orEmpty().let { list -> list.firstOrNull { it.id == id } ?: list.firstOrNull { it.name.equals(clean, true) } }
        val key = old?.id ?: java.util.UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val payload = GenerationFavoriteCodec.encode(listOf(GenerationFavorite(key, clean, options, now)))
        viewModelScope.launch { dao.put(FormFavoriteEntity(key, clean, payload, group, limitIn, limitOut, old?.isDefault == true, now)) }
    }

    fun delete(id: String) { viewModelScope.launch { dao.delete(id) } }

    fun setDefault(id: String?) { viewModelScope.launch { dao.setDefault(id) } }
}
