package ps.mgtik.hotspot.domain.support

import org.junit.Assert.*
import org.junit.Test

class TemplateBundleTest {
    private fun bundle() = TemplateBundle(
        categories = listOf(BundleCategory("c1", "الشبكة", 1)),
        templates = listOf(BundleTemplate("t1", "c1", "اعتذار", listOf("OUTAGE", "bad code!"), true, mapOf("STANDARD" to "نعتذر {{customer_name}}", "SHORT" to "نعتذر")))
    )

    @Test fun `round trip keeps content and drops malformed topic codes`() {
        val back = TemplateBundleCodec.decode(TemplateBundleCodec.encode(bundle())).getOrThrow()
        assertEquals(listOf("OUTAGE"), back.templates.single().topics)
        assertEquals("نعتذر {{customer_name}}", back.templates.single().variants["STANDARD"])
        assertTrue(back.templates.single().favorite)
    }

    @Test fun `rejects malformed or unsafe input as a whole`() {
        assertTrue(TemplateBundleCodec.decode("not json").isFailure)
        val noVariants = bundle().let { it.copy(templates = listOf(it.templates[0].copy(variants = emptyMap()))) }
        assertTrue(TemplateBundleCodec.decode(TemplateBundleCodec.encode(noVariants)).isFailure)
        val badKind = bundle().let { it.copy(templates = listOf(it.templates[0].copy(variants = mapOf("X" to "a")))) }
        assertTrue(TemplateBundleCodec.decode(TemplateBundleCodec.encode(badKind)).isFailure)
        val dup = bundle().let { it.copy(templates = it.templates + it.templates) }
        assertTrue(TemplateBundleCodec.decode(TemplateBundleCodec.encode(dup)).isFailure)
        val future = bundle().copy(version = 99)
        assertTrue(TemplateBundleCodec.decode(TemplateBundleCodec.encode(future)).isFailure)
    }

    @Test fun `seed upgrade replaces only untouched templates`() {
        fun read(n: String) = TemplateBundleCodec.decode(java.io.File("src/main/res/raw/$n.json").readText(Charsets.UTF_8)).getOrThrow()
        val old = read("support_template_seed_v1")
        val new = read("support_template_seed")
        val installed = old.templates.associate { it.id to it.variants }.toMutableMap()
        installed["seed_expired"] = mapOf("STANDARD" to "نص عدّله المستخدم")
        installed.remove("seed_ask_phone")
        val plan = TemplateSeedUpgrade.plan(installed, old, new)
        assertEquals(17, plan.size)
        assertTrue("seed_expired" !in plan && "seed_ask_phone" !in plan)
        assertTrue(TemplateSeedUpgrade.plan(plan, old, new).isEmpty())
    }

    @Test fun `bundled seed file is valid and contains the sensitive credentials template`() {
        val text = java.io.File("src/main/res/raw/support_template_seed.json").readText(Charsets.UTF_8)
        val b = TemplateBundleCodec.decode(text).getOrThrow()
        assertEquals(19, b.templates.size)
        assertTrue(b.templates.all { it.variants.keys == VariantKind.ALL.toSet() })
        // لا يُطلب من الموظف إدخال يدوي إلا بيانات الدخول
        b.templates.flatMap { it.variants.values }.forEach { body ->
            assertTrue(TemplateEngine.render(body, emptyMap()).missing.all { it == "username" || it == "password" })
        }
        assertTrue(b.templates.any { TemplateEngine.usesSensitive(it.variants.getValue("STANDARD")) })
        assertTrue(b.templates.all { t -> b.categories.any { it.id == t.categoryId } })
    }
}
