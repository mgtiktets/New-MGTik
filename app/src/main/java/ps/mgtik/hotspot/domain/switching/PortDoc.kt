package ps.mgtik.hotspot.domain.switching

/** توثيق منفذ كما أدخله المستخدم (بيانات يدوية، لا مكتشفة). */
data class PortDoc(
    val port: String,
    val label: String = "",
    val location: String = "",
    val deviceName: String = "",
    val deviceType: String = "",
    val mac: String = "",
    val ip: String = "",
    val vlan: String = "",
    val cable: String = "",
    val notes: String = "",
    val lastMaintenance: String = "",
    val updatedAt: Long = 0
) {
    enum class Field { LABEL, LOCATION, DEVICE_NAME, DEVICE_TYPE, MAC, IP, VLAN, CABLE, NOTES, LAST_MAINTENANCE }

    fun value(field: Field): String = when (field) {
        Field.LABEL -> label
        Field.LOCATION -> location
        Field.DEVICE_NAME -> deviceName
        Field.DEVICE_TYPE -> deviceType
        Field.MAC -> mac
        Field.IP -> ip
        Field.VLAN -> vlan
        Field.CABLE -> cable
        Field.NOTES -> notes
        Field.LAST_MAINTENANCE -> lastMaintenance
    }

    fun with(field: Field, value: String): PortDoc = when (field) {
        Field.LABEL -> copy(label = value)
        Field.LOCATION -> copy(location = value)
        Field.DEVICE_NAME -> copy(deviceName = value)
        Field.DEVICE_TYPE -> copy(deviceType = value)
        Field.MAC -> copy(mac = value)
        Field.IP -> copy(ip = value)
        Field.VLAN -> copy(vlan = value)
        Field.CABLE -> copy(cable = value)
        Field.NOTES -> copy(notes = value)
        Field.LAST_MAINTENANCE -> copy(lastMaintenance = value)
    }

    fun trimmed(): PortDoc = Field.entries.fold(this) { doc, f -> doc.with(f, doc.value(f).trim()) }

    /** سطر لكل حقل تغيّر: `LABEL: قديم → جديد`. فارغ = لا تغيير. */
    fun changesFrom(old: PortDoc?): String = Field.entries
        .filter { value(it) != (old?.value(it) ?: "") }
        .joinToString("\n") { "${it.name}: ${old?.value(it)?.ifEmpty { "—" } ?: "—"} → ${value(it).ifEmpty { "—" }}" }
}
