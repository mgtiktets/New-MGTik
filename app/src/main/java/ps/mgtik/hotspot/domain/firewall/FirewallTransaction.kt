package ps.mgtik.hotspot.domain.firewall

/**
 * Builds a RouterOS scheduler action that restores a firewall row if an operator
 * does not confirm a staged mutation. Values are quoted as RouterOS string literals.
 */
object FirewallTransaction {
    private val writableKey = Regex("[A-Za-z][A-Za-z0-9-]*")
    private val readOnly = setOf(".id", "bytes", "packets", "dynamic", "invalid", "running", "disabled-time")

    fun restoreEvent(table: String, id: String, snapshot: Map<String, String>, schedulerName: String): String {
        require(table in setOf("filter", "nat", "mangle", "raw")) { "Unsupported firewall table" }
        require(Regex("\\*[0-9A-Fa-f]+").matches(id)) { "Invalid RouterOS item id" }
        require(Regex("mgtik-fwtx[0-9a-f]{12}").matches(schedulerName)) { "Invalid transaction name" }

        val attributes = snapshot.entries
            .filter { (key, _) -> key !in readOnly && writableKey.matches(key) }
            .sortedBy { it.key }
            .joinToString(" ") { (key, value) -> "$key=${quote(value)}" }
        require(attributes.isNotBlank()) { "No restorable firewall attributes were found" }

        val path = "/ip firewall $table"
        val selector = "[$path find where .id=${quote(id)}]"
        return ":local item $selector; " +
            ":if ([:len \\$item] > 0) do={ $path set \\$item $attributes } " +
            "else={ $path add $attributes }; " +
            "/system scheduler remove [find where name=${quote(schedulerName)}]"
    }

    fun quote(value: String): String = "\"" + value
        .replace("\\\\", "\\\\\\\\")
        .replace("\"", "\\\\"")
        .replace("$", "\\\\$")
        .replace("\r", "")
        .replace("\n", "\\n") + "\""
}
