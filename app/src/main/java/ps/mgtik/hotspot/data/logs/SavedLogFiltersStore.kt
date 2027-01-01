package ps.mgtik.hotspot.data.logs

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.domain.logs.LogFilter
import ps.mgtik.hotspot.domain.logs.SavedLogFilter
import ps.mgtik.hotspot.domain.logs.SavedLogFilterCodec
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** مرشحات البحث المفضلة: SharedPreferences خاصة بالتطبيق، بلا Firestore. */
@Singleton
class SavedLogFiltersStore internal constructor(private val prefs: SharedPreferences?) {
    @Inject constructor(@ApplicationContext context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    private var memory: List<SavedLogFilter>? = null

    @Synchronized fun list(): List<SavedLogFilter> = memory ?: SavedLogFilterCodec.decode(prefs?.getString(KEY, null)).also { memory = it }

    @Synchronized fun save(name: String, filter: LogFilter): List<SavedLogFilter> {
        val n = name.trim()
        if (n.isEmpty() || filter.activeCount == 0) return list()
        val without = list().filterNot { it.name.equals(n, ignoreCase = true) }
        return persist(without + SavedLogFilter.of(UUID.randomUUID().toString(), n, filter))
    }

    @Synchronized fun delete(id: String): List<SavedLogFilter> = persist(list().filterNot { it.id == id })

    private fun persist(next: List<SavedLogFilter>): List<SavedLogFilter> {
        memory = next
        prefs?.edit()?.putString(KEY, SavedLogFilterCodec.encode(next))?.apply()
        return next
    }

    private companion object { const val FILE = "smart_logs_saved_filters"; const val KEY = "filters_v1" }
}
