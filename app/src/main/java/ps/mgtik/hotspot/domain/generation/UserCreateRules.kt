package ps.mgtik.hotspot.domain.generation

/** قواعد نموذج إنشاء مستخدم Hotspot الواحد (الدفعة يتحقق منها [HotspotGenerationPlanner]). */
object UserCreateRules {
    enum class Field { NAME, PROFILE, LIMIT_UPTIME, LIMIT_BYTES, LIMIT_IN, LIMIT_OUT, MAC, IP }
    enum class Problem { REQUIRED, DUPLICATE, UNKNOWN_PROFILE, FORMAT }

    private val UPTIME = Regex("^(\\d+[wdhms])+$|^\\d{1,3}:\\d{2}:\\d{2}$")
    private val MAC = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")
    private val IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)$")

    fun validate(
        name: String, o: HotspotGenerationPlanner.Options, limitIn: String, limitOut: String, mac: String, ip: String,
        existingNames: Set<String>, profiles: Set<String>
    ): Map<Field, Problem> = buildMap {
        if (name.isBlank()) put(Field.NAME, Problem.REQUIRED)
        else if (existingNames.any { it.equals(name.trim(), ignoreCase = true) }) put(Field.NAME, Problem.DUPLICATE)
        if (o.profile.isBlank()) put(Field.PROFILE, Problem.REQUIRED)
        else if (profiles.isNotEmpty() && o.profile !in profiles) put(Field.PROFILE, Problem.UNKNOWN_PROFILE)
        if (o.limitUptime.isNotBlank() && !UPTIME.matches(o.limitUptime.trim())) put(Field.LIMIT_UPTIME, Problem.FORMAT)
        fun bytes(f: Field, v: String) { if (v.isNotBlank() && HotspotGenerationPlanner.parseBytes(v) == null) put(f, Problem.FORMAT) }
        bytes(Field.LIMIT_BYTES, o.limitBytesTotal); bytes(Field.LIMIT_IN, limitIn); bytes(Field.LIMIT_OUT, limitOut)
        if (mac.isNotBlank() && !MAC.matches(mac.trim())) put(Field.MAC, Problem.FORMAT)
        if (ip.isNotBlank() && !IPV4.matches(ip.trim())) put(Field.IP, Problem.FORMAT)
    }

    /** اسم عشوائي غير مستعمل وفق نمط النموذج؛ null إن كان النمط غير صالح. */
    fun generateName(o: HotspotGenerationPlanner.Options, taken: Set<String>): String? = HotspotGenerationPlanner.plan(
        o.copy(
            count = 1, randomNumbers = true, profile = "x", passwordMode = HotspotGenerationPlanner.PasswordMode.SAME_AS_USERNAME,
            comment = "", limitUptime = "", limitBytesTotal = ""
        ), taken
    ).credentials.firstOrNull()?.username

    fun generatePassword(o: HotspotGenerationPlanner.Options): String? = HotspotGenerationPlanner.plan(
        HotspotGenerationPlanner.Options(
            count = 1, randomNumbers = true, digits = 8, profile = "x",
            passwordType = o.passwordType, passwordLength = o.passwordLength
        ), emptySet()
    ).credentials.firstOrNull()?.password
}
