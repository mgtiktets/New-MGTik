package ps.mgtik.hotspot.domain.advertising

data class HotspotServerRow(val name: String, val profile: String, val disabled: Boolean)
data class HotspotProfileRow(val name: String, val htmlDirectory: String, val htmlDirectoryOverride: String)
data class LoginCandidate(val path: String, val servers: List<String>)

/**
 * يحدد ملف login.html الفعلي: لكل خادم Hotspot مفعّل ملف الـ profile الخاص به، والمجلد = html-directory-override
 * (RouterOS 7) إن وُجد وإلا html-directory، وإلا "hotspot". لا تخمين: لا نعتمد إلا ملفاً ثبت وجوده على الراوتر.
 */
object AdLoginResolver {
    const val LOGIN_FILE = "login.html"
    private const val DEFAULT_DIR = "hotspot"
    private val SAFE_PATH = Regex("^[\\p{L}\\p{N}._ /-]+$")

    sealed interface Resolution {
        data class Resolved(val candidate: LoginCandidate) : Resolution
        /** أكثر من خادم يستعمل مجلدات مختلفة: يجب أن يختار المستخدم. */
        data class Ambiguous(val candidates: List<LoginCandidate>) : Resolution
        object NoServer : Resolution
        data class NoFile(val expectedPaths: List<String>) : Resolution
    }

    /** المسار يُمرَّر لأوامر FTP: نمنع أي محرف تحكم (حقن أوامر) و"..". */
    fun isSafePath(path: String): Boolean =
        path.isNotBlank() && !path.startsWith("/") && SAFE_PATH.matches(path) && path.split("/").none { it == ".." || it.isEmpty() }

    fun expectedPath(profile: HotspotProfileRow?): String {
        val ovr = profile?.htmlDirectoryOverride?.trim().orEmpty()
        val dir = ovr.ifEmpty { profile?.htmlDirectory?.trim().orEmpty() }.ifEmpty { DEFAULT_DIR }
        return dir.trim('/') + "/" + LOGIN_FILE
    }

    /** المسارات المتوقعة (الآمنة فقط) مع الخوادم المستعملة لكل منها. */
    fun expectedPaths(servers: List<HotspotServerRow>, profiles: List<HotspotProfileRow>): Map<String, List<String>> {
        val byPath = LinkedHashMap<String, MutableList<String>>()
        for (s in servers.filter { !it.disabled }) {
            val path = expectedPath(profiles.firstOrNull { it.name == s.profile })
            if (isSafePath(path)) byPath.getOrPut(path) { mutableListOf() }.add(s.name)
        }
        return byPath
    }

    fun resolve(servers: List<HotspotServerRow>, profiles: List<HotspotProfileRow>, existing: Set<String>): Resolution {
        if (servers.none { !it.disabled }) return Resolution.NoServer
        val byPath = expectedPaths(servers, profiles)
        val found = byPath.entries.filter { it.key in existing }.map { LoginCandidate(it.key, it.value.toList()) }
        return when {
            found.size == 1 -> Resolution.Resolved(found[0])
            found.size > 1 -> Resolution.Ambiguous(found)
            else -> Resolution.NoFile(byPath.keys.toList())
        }
    }
}
