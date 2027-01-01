package ps.mgtik.hotspot.domain.support

import org.junit.Assert.*
import org.junit.Test

class TemplateEngineTest {
    @Test fun `variables are listed once in order`() {
        assertEquals(listOf("username", "password"), TemplateEngine.variablesOf("{{username}} {{ password }} {{username}}"))
    }

    @Test fun `renders known values and reports missing ones`() {
        val r = TemplateEngine.render("اسم المستخدم: {{username}} / {{package_name}}", mapOf("username" to "ali", "package_name" to " "))
        assertEquals("اسم المستخدم: ali / {{package_name}}", r.text)
        assertEquals(listOf("package_name"), r.missing); assertFalse(r.complete)
    }

    @Test fun `inserted values are not interpreted again`() {
        val r = TemplateEngine.render("{{customer_name}}", mapOf("customer_name" to "{{password}}", "password" to "secret"))
        assertEquals("{{password}}", r.text)
    }

    @Test fun `sensitive variable is flagged and preview is masked`() {
        val r = TemplateEngine.render("كلمة المرور: {{password}}", mapOf("password" to "p4ss"))
        assertTrue(r.usesSensitive)
        assertEquals("🔒 بيانات دخول", TemplateEngine.safePreview(r))
        assertFalse(TemplateEngine.safePreview(r).contains("p4ss"))
    }

    @Test fun `plain preview is whitespace-collapsed and capped at 80`() {
        val r = TemplateEngine.render("a\n\n b ".repeat(40), emptyMap())
        assertTrue(TemplateEngine.safePreview(r).length <= 80)
        assertFalse(TemplateEngine.safePreview(r).contains("\n"))
    }

    @Test fun `text without variables is unchanged and complete`() {
        val r = TemplateEngine.render("نسعد بخدمتكم", emptyMap())
        assertTrue(r.complete); assertFalse(r.usesSensitive); assertEquals("نسعد بخدمتكم", r.text)
    }
}
