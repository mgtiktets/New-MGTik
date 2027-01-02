package ps.mgtik.hotspot.domain.governance.config

import javax.inject.Inject

/**
 * قراءة تصدير RouterOS النصي فقط. لا ينفذ أي أمر من الملف.
 * ملفات .backup الثنائية مرفوضة عمداً لأنها تحتاج محللاً متوافقاً مع RouterOS.
 */
class RscSnapshotImporter @Inject constructor(fingerprinter: SecretFingerprinter) {
    private val normalizer = ConfigNormalizer(fingerprinter)

    fun parse(text: String, routerId: String, rosVersion: String, now: Long = System.currentTimeMillis()): ConfigSnapshot {
        require(text.isNotBlank()) { "الملف فارغ" }
        require(!text.startsWith("\u001f\u008b")) { "الملف مضغوط أو ثنائي؛ ارفع تصدير RouterOS النصي بصيغة .rsc" }
        val rows = linkedMapOf<SectionId, MutableList<Map<String, String>>>()
        var current: SectionId? = null
        val knownPaths = SectionId.entries.sortedByDescending { it.path.length }
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val matched = knownPaths.firstOrNull { id ->
                val cliPath = "/" + id.path.removePrefix("/").replace("/", " ")
                line.startsWith(cliPath) && (line.length == cliPath.length || line[cliPath.length].isWhitespace())
            }
            val commandLine = if (matched != null) {
                current = matched
                rows.getOrPut(matched) { mutableListOf() }
                val cliPath = "/" + matched.path.removePrefix("/").replace("/", " ")
                line.substring(cliPath.length).trim()
            } else line
            val section = current ?: return@forEach
            if (commandLine.isEmpty()) return@forEach
            val command = commandLine.substringBefore(' ').substringBefore('\t')
            if (command != "add" && command != "set") return@forEach
            val args = parseArguments(commandLine.substringAfter(command).trim())
            if (args.isNotEmpty()) rows.getOrPut(section) { mutableListOf() }.add(args)
        }

        require(rows.isNotEmpty()) { "لم أجد أقسام إعدادات مدعومة في ملف RSC" }
        val sections = rows.mapValues { (id, values) ->
            ConfigSection(id, SectionStatus.CAPTURED, normalizer.normalize(id, values))
        }
        return ConfigSnapshot(
            routerId = routerId,
            rosVersion = rosVersion.ifBlank { "غير معروف (ملف مستورد)" },
            takenAtMs = now,
            reason = CaptureReason.EXTERNAL_CHANGE,
            requested = sections.keys,
            sections = sections
        )
    }

    private fun parseArguments(source: String): Map<String, String> {
        val tokens = mutableListOf<String>()
        val token = StringBuilder()
        var quoted = false
        var bracketDepth = 0
        var escaped = false
        source.forEach { c ->
            when {
                escaped -> { token.append(c); escaped = false }
                c == '\\' -> escaped = true
                c == '"' -> quoted = !quoted
                !quoted && c == '[' -> bracketDepth++
                !quoted && c == ']' -> if (bracketDepth > 0) bracketDepth--
                bracketDepth > 0 -> Unit
                c.isWhitespace() && !quoted -> if (token.isNotEmpty()) { tokens += token.toString(); token.setLength(0) }
                else -> token.append(c)
            }
        }
        if (escaped) token.append('\\')
        if (token.isNotEmpty()) tokens += token.toString()
        return tokens.mapNotNull { part ->
            val at = part.indexOf('=')
            if (at <= 0) null else part.substring(0, at) to part.substring(at + 1)
        }.toMap()
    }
}
