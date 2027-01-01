package ps.mgtik.hotspot.data.support

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.data.support.SupportVariables.Source

class SupportVariablesTest {
    private val src = Source(customerName = " علي ", username = "u1", password = "pw", packageName = "", agentName = null)

    @Test fun `blank and missing values are omitted so they surface as missing fields`() {
        val m = SupportVariables.build(src, includePassword = true)
        assertEquals("علي", m["customer_name"]); assertFalse("package_name" in m); assertFalse("agent_name" in m)
    }

    @Test fun `password only when explicitly allowed`() {
        assertEquals("pw", SupportVariables.build(src, includePassword = true)["password"])
        assertFalse("password" in SupportVariables.build(src, includePassword = false))
    }

    @Test fun `bulk values never contain a password`() {
        assertFalse("password" in SupportVariables.forBulk("علي", "+970597123456", "u1", "سامر"))
    }

    @Test fun `all fields are mapped and trimmed without recursion`() {
        val full = Source(" a ", " b ", " c ", " d ", " e ", " f ", " g ", " h ", " i ", " j ", " k ")
        val m = SupportVariables.build(full, includePassword = true)
        assertEquals(12, m.size) // 11 حقلاً + first_name المشتق من الاسم
        assertTrue(m.values.all { it == it.trim() && it.isNotEmpty() })
        assertEquals("k", m["agent_name"])
    }
}
