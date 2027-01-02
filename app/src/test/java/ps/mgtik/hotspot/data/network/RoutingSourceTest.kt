package ps.mgtik.hotspot.data.network

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.core.network.RouterOsRestClient
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.routing.RoutingTemplates

class RoutingSourceTest {
    private class FakeRouterApi(
        private val version: String = "7.15.3",
        private val failOnPath: String? = null
    ) : RouterApi {
        override val kind = RouterConnectionType.REST
        override val port = 80
        val rows = linkedMapOf<String, MutableList<MutableMap<String, String>>>()
        val addedPaths = mutableListOf<String>()

        override suspend fun print(
            path: String,
            query: Map<String, String>,
            props: List<String>
        ): List<JsonObject> {
            if (path == "/system/resource") {
                return listOf(JsonObject(mapOf("version" to JsonPrimitive(version))))
            }
            return rows[path].orEmpty().map { row ->
                JsonObject(row.mapValues { JsonPrimitive(it.value) })
            }
        }

        override suspend fun add(path: String, attrs: Map<String, Any?>) {
            addedPaths += path
            if (path == failOnPath) error("simulated connection loss during add")
            val row = attrs.mapValues { it.value.toString() }.toMutableMap()
            row[".id"] = "*${rows.values.sumOf { it.size } + 1}"
            if (path == "/system/scheduler") {
                row["next-run"] = "jan/02/2027 12:05:00"
                row["run-count"] = "0"
                row["disabled"] = "false"
            }
            rows.getOrPut(path) { mutableListOf() }.add(row)
        }

        override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) = Unit

        override suspend fun remove(path: String, ref: String): Boolean {
            val target = rows[path]?.firstOrNull { it[".id"] == ref } ?: return false
            rows[path]?.remove(target)
            return true
        }

        override suspend fun action(path: String, action: String, ref: String?) = Unit
        override fun close() = Unit
    }

    private val config = RouterConfig(
        host = "10.0.0.1",
        port = 80,
        username = "test",
        password = "test",
        connectionType = RouterConnectionType.REST
    )

    @Test
    fun partial_v7_policy_apply_failure_removes_tagged_changes_and_guard() = runBlocking {
        val api = FakeRouterApi(failOnPath = "/routing/rule")
        val manager = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = api }
        val source = RoutingSource(manager)
        val plan = RoutingTemplates.build(
            RoutingTemplates.Template.POLICY,
            "10.5.50.0/24",
            "10.0.1.1",
            "mgtik-rt123"
        )

        val result = source.apply(config, "mgtik-rt123", plan)

        assertTrue("Expected apply to fail", result is AppResult.Error)
        assertTrue(api.addedPaths.contains("/system/scheduler"))
        assertTrue(api.addedPaths.contains("/routing/table"))
        assertTrue(api.addedPaths.contains("/ip/route"))
        assertTrue(api.addedPaths.contains("/routing/rule"))
        assertTrue(
            "Rollback must remove the temporary scheduler guard",
            api.rows["/system/scheduler"].orEmpty().isEmpty()
        )
        assertTrue(
            "Rollback must remove the operation-owned routing table",
            api.rows["/routing/table"].orEmpty().isEmpty()
        )
        assertTrue(
            "Rollback must remove partially-added routes",
            api.rows["/ip/route"].orEmpty().isEmpty()
        )
        assertTrue(
            "Rollback must leave no policy rules",
            api.rows["/routing/rule"].orEmpty().isEmpty()
        )
    }

    @Test
    fun v6_apply_then_confirm_keeps_route_and_removes_only_guard() = runBlocking {
        val api = FakeRouterApi(version = "6.49.17")
        val manager = RouterConnectionManager(RouterOsRestClient()).also { it.apiOverride = api }
        val source = RoutingSource(manager)
        val plan = RoutingTemplates.build(
            RoutingTemplates.Template.STATIC,
            "10.20.0.0/24",
            "10.0.0.1",
            "mgtik-rtv6"
        )

        val applied = source.apply(config, "mgtik-rtv6", plan)
        assertTrue("Expected v6 apply to succeed", applied is AppResult.Success)
        assertTrue(api.rows["/ip/route"].orEmpty().any { it["comment"] == "mgtik-rtv6:0" })
        assertTrue(api.rows["/system/scheduler"].orEmpty().isNotEmpty())

        val confirmed = source.confirm(config, "mgtik-rtv6")
        assertTrue("Expected confirmation to succeed", confirmed is AppResult.Success)
        assertTrue(
            "Confirmation commits the route but removes the rollback guard",
            api.rows["/ip/route"].orEmpty().any { it["comment"] == "mgtik-rtv6:0" }
        )
        assertTrue(api.rows["/system/scheduler"].orEmpty().isEmpty())
    }
}
