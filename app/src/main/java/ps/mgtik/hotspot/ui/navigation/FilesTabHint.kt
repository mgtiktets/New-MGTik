package ps.mgtik.hotspot.ui.navigation

/** تلميح لمرة واحدة: يفتح مدير الملفات على تبويب التنظيف (من وحدة Cleanup). */
object FilesTabHint {
    @Volatile private var wantsCleanup = false
    fun cleanup() { wantsCleanup = true }
    fun consume(): Boolean = wantsCleanup.also { wantsCleanup = false }
}
