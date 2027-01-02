package ps.mgtik.hotspot.domain.routing

/**
 * RouterOS routing command dialect.
 *
 * The template builder remains the source of validated intent. This adapter converts
 * that intent to the version-specific RouterOS API paths and attributes.
 */
enum class RouterOsMajorVersion { V6, V7 }

object RoutingCommandDialect {
    private const val TABLE_SUFFIX = "-table"

    fun adapt(
        items: List<RoutingTemplates.Item>,
        version: RouterOsMajorVersion,
        operationTag: String
    ): List<RoutingTemplates.Item> {
        if (version == RouterOsMajorVersion.V6) return items

        val hasPolicy = items.any { it.attrs["routing-mark"] != null }
        if (!hasPolicy) return items

        val tableName = items.firstNotNullOfOrNull { it.attrs["routing-mark"] }
            ?: error("Policy route is missing its routing table")
        require(tableName == operationTag + TABLE_SUFFIX) {
            "Routing table name does not match the operation tag"
        }

        val result = mutableListOf<RoutingTemplates.Item>()
        // RouterOS v7 requires custom tables to exist before routes/rules reference them.
        result += RoutingTemplates.Item(
            "/routing/table",
            mapOf("name" to tableName, "fib" to "true", "comment" to "$operationTag:table")
        )

        items.forEach { item ->
            when {
                item.path == "/ip/route" && item.attrs.containsKey("routing-mark") -> {
                    val attrs = item.attrs - "routing-mark" + ("routing-table" to tableName)
                    result += item.copy(attrs = attrs)
                }
                item.path == "/ip/route/rule" -> {
                    val attrs = item.attrs.toMutableMap()
                    attrs["action"] = "lookup-only-in-table"
                    result += item.copy(path = "/routing/rule", attrs = attrs)
                }
                else -> result += item
            }
        }
        return result
    }
}
