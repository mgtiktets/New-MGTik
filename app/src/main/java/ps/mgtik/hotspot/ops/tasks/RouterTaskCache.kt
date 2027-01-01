package ps.mgtik.hotspot.ops.tasks

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class RouterTasksSnapshot(val atMs: Long, val entries: List<RouterSchedulerEntry>)

/**
 * آخر قراءة ناجحة لمجدول كل راوتر، للعرض عند انقطاع الاتصال فقط. ليست جدولة موازية: لا يُنفَّذ منها شيء ولا تُكتب إلى الراوتر.
 * النصوص منقّاة من الأسرار قبل الحفظ (انظر [RouterSchedulerEntry]).
 */
@Singleton
class RouterTaskCache @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("tasks_center_router", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun read(routerKey: String): RouterTasksSnapshot? = prefs.getString(routerKey, null)?.let {
        try {
            json.decodeFromString(RouterTasksSnapshot.serializer(), it)
        } catch (e: IllegalArgumentException) { // يشمل SerializationException
            null
        }
    }

    fun write(routerKey: String, snapshot: RouterTasksSnapshot) {
        prefs.edit().putString(routerKey, json.encodeToString(RouterTasksSnapshot.serializer(), snapshot)).apply()
    }
}
