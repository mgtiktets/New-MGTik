package ps.mgtik.hotspot.ui.navigation

/** تمرير لمرة واحدة بين حظر الأجهزة ومكافحة المشاركة (يبقى كلٌّ خدمة مستقلة). */
object AccessHandoff {
    data class Device(val query: String, val reason: String?)

    private var device: Device? = null
    private var user: String? = null

    fun openDevice(query: String, reason: String?) { device = Device(query, reason) }
    fun openUser(name: String) { user = name }
    fun takeDevice(): Device? = device.also { device = null }
    fun takeUser(): String? = user.also { user = null }
}
