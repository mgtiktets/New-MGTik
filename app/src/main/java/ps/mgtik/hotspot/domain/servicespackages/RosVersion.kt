package ps.mgtik.hotspot.domain.servicespackages

/** إصدار RouterOS مثل "6.49.23 (long-term)" أو "7.15beta4"؛ الترتيب: beta < rc < المستقر. */
data class RosVersion(val major: Int, val minor: Int, val patch: Int, val stage: Int, val stageNumber: Int) : Comparable<RosVersion> {
    override fun compareTo(other: RosVersion): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch }, { it.stage }, { it.stageNumber })

    companion object {
        private val PATTERN = Regex("""^\s*(\d+)\.(\d+)(?:\.(\d+))?(?:(alpha|beta|rc)(\d+))?(?=\s|$)""")

        fun parse(text: String?): RosVersion? {
            val m = PATTERN.find(text ?: return null) ?: return null
            val (major, minor, patch, stage, number) = m.destructured
            val rank = when (stage) { "alpha" -> 0; "beta" -> 1; "rc" -> 2; else -> 3 }
            return RosVersion(
                major.toIntOrNull() ?: return null, minor.toIntOrNull() ?: return null,
                patch.toIntOrNull() ?: 0, rank, number.toIntOrNull() ?: 0
            )
        }
    }
}
