package ps.mgtik.hotspot.ops.work

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.ops.core.AlertState
import ps.mgtik.hotspot.ops.core.AlertStateCodec
import javax.inject.Inject
import javax.inject.Singleton

/** حالة التنبيهات (متى رُصد الشرط ومتى أُشعر به) في SharedPreferences منفصلة؛ تصمد عبر إعادة تشغيل العملية. */
@Singleton
class OpsAlertStateStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("ops_alert_state", Context.MODE_PRIVATE)
    fun load(): Map<String, AlertState> = AlertStateCodec.decode(prefs.getString(KEY, null))
    fun save(state: Map<String, AlertState>) { prefs.edit().putString(KEY, AlertStateCodec.encode(state)).apply() }
    private companion object { const val KEY = "state" }
}
