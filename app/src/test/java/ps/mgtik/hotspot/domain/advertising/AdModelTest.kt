package ps.mgtik.hotspot.domain.advertising

import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.domain.advertising.AdValidator.Issue

class AdModelTest {
    private val popup = AdSpec(kind = AdKind.POPUP, content = AdContent(title = "عرض", text = "نص"))
    private val ticker = AdSpec(kind = AdKind.TICKER, content = AdContent(messages = listOf("خبر")))
    private fun issues(s: AdSpec) = AdValidator.validate(s)
    private fun link(id: String = "a1") = AdAction(id, AdActionType.LINK, "اذهب", url = "https://shop.test/x")

    // ───────── القوالب ─────────
    @Test fun `every built-in template is valid in both languages, renders and is accepted by the codec`() {
        for (texts in listOf(TemplateTexts.AR, TemplateTexts.EN)) {
            val all = AdTemplates.builtIn(texts)
            assertEquals(14, all.size)
            assertEquals("ids unique", all.size, all.map { it.id }.toSet().size)
            for (t in all) {
                assertEquals(t.nameKey + " " + issues(t.spec), emptyList<Issue>(), issues(t.spec))
                assertTrue(t.spec.placement in t.spec.kind.placements)
                val body = AdRenderer.render("AD-1", t.spec)
                assertTrue(t.id, AdBlockCodec.upsert("<html><body></body></html>", "AD-1", body) is AdBlockCodec.Edit.Ok)
                assertFalse(t.id + " contains dollar", body.contains("$"))
                assertTrue(t.id + " uses placeholder data", AdAdvisor.warnings(t.spec).let { w -> AdSamples.isPlaceholder(t.spec) == (AdAdvisor.Warning.PlaceholderContent in w) })
            }
        }
    }

    @Test fun `templates cover the four requested families and instantiate as independent copies`() {
        val kinds = AdTemplates.builtIn().map { it.spec.kind }.toSet()
        assertEquals(AdKind.values().toSet(), kinds)
        val t = AdTemplates.find("builtin.popup_offer")!!
        val a = t.instantiate()
        assertEquals(t.id, a.templateId)
        val edited = a.copy(content = a.content.copy(title = "x"))
        assertNotEquals(t.spec.content.title, edited.content.title)
    }

    @Test fun `applying a template keeps the ad content`() {
        val mine = popup.copy(content = AdContent(title = "My title", text = "My text"))
        val applied = mine.withTemplate(AdTemplates.find("builtin.popup_sheet")!!)
        assertEquals("My title", applied.content.title)
        assertEquals(AdPlacement.BOTTOM, applied.placement)
        assertEquals("builtin.popup_sheet", applied.templateId)
        val blank = popup.copy(content = AdContent()).withTemplate(AdTemplates.find("builtin.popup_sheet")!!)
        assertTrue(blank.content.title.isNotBlank())
    }

    @Test fun `themes change colours only`() {
        val base = AdAppearance(titleSize = 30, maxWidth = 500, padding = 30)
        val d = AdTheme.DARK.applyTo(base)
        assertEquals(30, d.titleSize); assertEquals(500, d.maxWidth); assertEquals(30, d.padding)
        assertEquals("#1E1E2E", d.backgroundColor)
    }

    // ───────── المدقّق ─────────
    @Test fun `content rules per kind`() {
        assertEquals(listOf(Issue.CONTENT_EMPTY), issues(popup.copy(content = AdContent())))
        assertTrue(issues(popup.copy(content = AdContent(imageUrl = "https://a.test/i.png"))).isEmpty())
        assertEquals(listOf(Issue.CONTENT_EMPTY), issues(ticker.copy(content = AdContent(messages = listOf(" ")))))
        assertTrue(Issue.TOO_MANY_MESSAGES in issues(ticker.copy(content = AdContent(messages = List(7) { "m" }))))
        assertEquals(listOf(Issue.CONTENT_EMPTY), issues(AdSpec(kind = AdKind.ALERT, content = AdContent(imageUrl = "https://a.test/i.png"))))
        assertTrue(Issue.BAD_IMAGE_URL in issues(popup.copy(content = popup.content.copy(imageUrl = "ftp://x/y.png"))))
        assertTrue(Issue.FIELD_TOO_LONG in issues(popup.copy(content = popup.content.copy(title = "x".repeat(121)))))
    }

    @Test fun `placement must suit the kind`() {
        assertTrue(Issue.PLACEMENT_NOT_ALLOWED in issues(ticker.copy(placement = AdPlacement.CENTER)))
        assertTrue(Issue.PLACEMENT_NOT_ALLOWED in issues(popup.copy(placement = AdPlacement.INLINE)))
        AdKind.values().forEach { k -> k.placements.forEach { p ->
            val base = AdTemplates.builtIn().first { it.spec.kind == k }.spec
            assertTrue("$k/$p", Issue.PLACEMENT_NOT_ALLOWED !in issues(base.copy(placement = p)))
        } }
    }

    @Test fun `a blocking popup can never be left without a way out`() {
        val none = popup.behavior.copy(closeButton = CloseButton.HIDDEN, closeOnBackdrop = false, autoCloseSeconds = 0)
        assertTrue(Issue.NO_DISMISS_PATH in issues(popup.copy(behavior = none)))
        assertTrue(Issue.NO_DISMISS_PATH in issues(popup.copy(behavior = none.copy(closeOnBackdrop = true), placement = AdPlacement.FULLSCREEN)))
        assertTrue(Issue.NO_DISMISS_PATH !in issues(popup.copy(behavior = none.copy(autoCloseSeconds = 10))))
        assertTrue(Issue.NO_DISMISS_PATH !in issues(popup.copy(behavior = none, actions = listOf(AdAction("a1", AdActionType.CLOSE, "ok")))))
        assertTrue(Issue.NO_DISMISS_PATH !in issues(popup.copy(behavior = none.copy(closeOnBackdrop = true))))
        assertTrue(Issue.NO_DISMISS_PATH !in issues(popup.copy(behavior = none.copy(closeButton = CloseButton.DELAYED))))
        // الأشرطة غير حاجبة: تحذير لا خطأ
        val bar = ticker.copy(behavior = AdBehavior(closeButton = CloseButton.HIDDEN))
        assertTrue(issues(bar).isEmpty())
        assertTrue(AdAdvisor.Warning.NotDismissible in AdAdvisor.warnings(bar))
    }

    @Test fun `action rules`() {
        fun with(vararg a: AdAction, c: AdContent = popup.content) = popup.copy(content = c, actions = a.toList())
        assertTrue(issues(with(link())).isEmpty())
        assertTrue(Issue.ACTION_URL_INVALID in issues(with(link().copy(url = "javascript:alert(1)"))))
        assertTrue(Issue.ACTION_URL_INVALID in issues(with(link().copy(url = null))))
        assertTrue(Issue.ACTION_LABEL_EMPTY in issues(with(link().copy(label = " "))))
        assertTrue(Issue.DUPLICATE_ACTION_ID in issues(with(link("x"), link("x"))))
        assertTrue(Issue.BAD_ACTION_ID in issues(with(link("a b"))))
        assertTrue(Issue.TOO_MANY_ACTIONS in issues(with(*Array(5) { link("a$it") })))
        assertTrue(Issue.LEARN_MORE_EMPTY in issues(with(AdAction("a1", AdActionType.LEARN_MORE, "more"))))
        assertTrue(issues(with(AdAction("a1", AdActionType.LEARN_MORE, "more"), c = popup.content.copy(details = "d"))).isEmpty())
        assertTrue(issues(with(AdAction("a1", AdActionType.LEARN_MORE, "more", url = "https://a.test"))).isEmpty())
        assertTrue(Issue.ACTION_PHONE_INVALID in issues(with(AdAction("a1", AdActionType.CALL, "c", phone = "12ab"))))
        assertTrue(issues(with(AdAction("a1", AdActionType.CALL, "c", phone = "+970599123456"))).isEmpty())
        assertTrue(Issue.ACTION_PHONE_INVALID in issues(with(AdAction("a1", AdActionType.WHATSAPP, "w", phone = null))))
        assertTrue(Issue.ACTION_RANGE in issues(with(AdAction("a1", AdActionType.HIDE, "h", hideMinutes = -1))))
        assertTrue(Issue.ACTION_RANGE in issues(with(AdAction("a1", AdActionType.CLOSE, "h", revealAfterSeconds = 61))))
        // الشريط لا يعرض أزرار نصية فلا يُشترط نص للإجراء
        assertTrue(issues(ticker.copy(actions = listOf(link().copy(label = "")))).isEmpty())
    }

    @Test fun `behavior and rules ranges`() {
        assertTrue(Issue.BEHAVIOR_RANGE in issues(popup.copy(behavior = popup.behavior.copy(autoCloseSeconds = 601))))
        assertTrue(Issue.BEHAVIOR_RANGE in issues(popup.copy(behavior = popup.behavior.copy(closeButton = CloseButton.DELAYED, closeRevealSeconds = 31))))
        assertTrue(Issue.BEHAVIOR_RANGE in issues(popup.copy(behavior = popup.behavior.copy(animationMs = 5000))))
        assertTrue(Issue.CLICKABLE_WITHOUT_LINK in issues(popup.copy(behavior = popup.behavior.copy(clickableBody = true))))
        assertTrue(issues(popup.copy(behavior = popup.behavior.copy(clickableBody = true), actions = listOf(link()))).isEmpty())
        fun r(f: AdDisplayRules.() -> AdDisplayRules) = popup.copy(rules = AdDisplayRules().f())
        assertTrue(Issue.RULES_RANGE in issues(r { copy(frequency = AdFrequency.INTERVAL, intervalMinutes = 0) }))
        assertTrue(Issue.RULES_RANGE in issues(r { copy(reappear = AdReappear(ReappearTrigger.TIMER, 5, 3)) }))
        assertTrue(Issue.RULES_RANGE in issues(r { copy(reappear = AdReappear(ReappearTrigger.TIMER, 60, 99)) }))
        assertTrue(Issue.RULES_RANGE in issues(r { copy(priority = 10) }))
        assertTrue(Issue.SCHEDULE_INVALID in issues(r { copy(schedule = AdSchedule(startAtMs = 10, endAtMs = 5)) }))
        assertTrue(Issue.SCHEDULE_INVALID in issues(r { copy(schedule = AdSchedule(daysMask = 0)) }))
        assertTrue(Issue.SCHEDULE_INVALID in issues(r { copy(schedule = AdSchedule(fromMinute = 60, toMinute = 60)) }))
        assertTrue(issues(r { copy(schedule = AdSchedule(fromMinute = 22 * 60, toMinute = 6 * 60)) }).isEmpty())  // يعبر منتصف الليل
    }

    @Test fun `colours and style numbers are validated`() {
        assertTrue(Issue.BAD_COLOR in issues(popup.copy(appearance = AdAppearance(backgroundColor = "red"))))
        assertTrue(Issue.BAD_COLOR in issues(popup.copy(appearance = AdAppearance(gradientTo = "url(x)"))))
        assertTrue(Issue.STYLE_RANGE in issues(popup.copy(appearance = AdAppearance(titleSize = 99))))
        assertTrue(Issue.STYLE_RANGE in issues(ticker.copy(appearance = AdAppearance(barHeight = 10))))
    }

    @Test fun `huge inline image is rejected as too large`() {
        val big = "data:image/png;base64," + "A".repeat(90_000)
        assertTrue(Issue.TOO_LARGE in issues(popup.copy(content = popup.content.copy(imageUrl = big))))
    }

    @Test fun `advisor flags contrast external hosts schedule clock and short auto close`() {
        val w = AdAdvisor.warnings(popup.copy(appearance = AdAppearance(backgroundColor = "#FFFFFF", textColor = "#EEEEEE"), actions = listOf(link()),
            behavior = popup.behavior.copy(autoCloseSeconds = 3), rules = AdDisplayRules(schedule = AdSchedule(daysMask = 31))))
        assertTrue(w.any { it is AdAdvisor.Warning.LowContrast && it.where == AdAdvisor.Where.TEXT })
        assertTrue(w.any { it is AdAdvisor.Warning.ExternalHosts && "shop.test" in it.hosts })
        assertTrue(AdAdvisor.Warning.UsesDeviceClock in w && AdAdvisor.Warning.ShortAutoClose in w)
        assertTrue(AdAdvisor.warnings(popup.copy(content = AdContent())).isEmpty())
    }

    // ───────── المولّد والسكربت ─────────
    @Test fun `css is scoped and nothing touches the host page`() {
        for (t in AdTemplates.builtIn()) {
            val s = AdRenderer.render("AD-1", t.spec)
            val css = s.substringAfter("<style>").substringBefore("</style>").lines().filter { it.isNotBlank() }
            assertTrue(t.id + ": " + css.firstOrNull { !(it.startsWith("#mgtik-ad-AD-1") || it.startsWith("@keyframes mgtik-") || it.startsWith("@media")) },
                css.all { it.startsWith("#mgtik-ad-AD-1") || it.startsWith("@keyframes mgtik-") || it.startsWith("@media (prefers-reduced-motion:reduce){#mgtik-ad-AD-1") })
            assertFalse(s.contains("<form") || s.contains("document.write") || s.contains("document.body") || s.contains("<iframe"))
            assertTrue(s.trimEnd().endsWith("</div>"))
        }
    }

    @Test fun `runtime is ES5, dollar free, global free and wrapped`() {
        val js = AdRuntime.script("AD-1")
        assertFalse(js.contains("$"))
        assertTrue(js.startsWith("(function(){try{") && js.trimEnd().endsWith("}catch(e){}})();"))
        listOf("=>", "let ", "const ", "`", "async ", "window.__", "fetch(", "XMLHttpRequest", "eval(", "innerHTML=" + "location").forEach { assertFalse(it, js.contains(it)) }
        assertFalse(js.contains("document.write"))
        assertTrue(AdRuntime.script("AD-1").contains("mgtik-ad-AD-1"))
        assertEquals(1, Regex("<script>").findAll(AdRenderer.render("AD-1", popup)).count())
    }

    @Test fun `config attribute only carries validated numbers and enums`() {
        val s = AdRenderer.render("AD-1", popup.copy(content = AdContent(title = "\"><script>alert(1)</script>"), rules = AdDisplayRules(frequency = AdFrequency.INTERVAL, intervalMinutes = 90)))
        val cfg = Regex("data-cfg=\"([^\"]*)\"").find(s)!!.groupValues[1].replace("&quot;", "\"").replace("&amp;", "&")
        val o = kotlinx.serialization.json.Json.parseToJsonElement(cfg) as kotlinx.serialization.json.JsonObject
        assertEquals("\"INTERVAL\"", o["fr"].toString()); assertEquals("90", o["iv"].toString()); assertEquals("0", o["pv"].toString())
        assertTrue(o["sc"].toString() == "null")
        assertFalse(cfg.contains("alert"))
        assertFalse(s.contains("<script>alert"))
        val prev = AdRenderer.render("AD-1", popup, preview = true)
        assertTrue(prev.contains("&quot;pv&quot;:1"))
    }

    @Test fun `user text is escaped and routeros variables are neutralised`() {
        val s = AdRenderer.render("AD-1", popup.copy(content = AdContent(title = "<script>alert(1)</script>", text = "\$(password) & more", details = "\$(x)"),
            actions = listOf(AdAction("a1", AdActionType.LEARN_MORE, "\$(l)"))))
        assertFalse(s.contains("<script>alert")); assertTrue(s.contains("&lt;script&gt;")); assertFalse(s.contains("$"))
    }

    @Test fun `whatsapp link is built safely`() {
        val s = AdRenderer.render("AD-1", popup.copy(actions = listOf(AdAction("a1", AdActionType.WHATSAPP, "w", phone = "+970599123456", message = "مرحبا \"x\" \$(y) 50%"))))
        val href = Regex("href=\"([^\"]*)\"").find(s)!!.groupValues[1]
        assertTrue(href.startsWith("https://wa.me/970599123456?text="))
        assertFalse(href.contains(" ") || href.contains("\"") || href.contains("$") || href.contains("+"))
    }

    @Test fun `kinds produce their own markup only`() {
        val p = AdRenderer.render("AD-1", popup); val t = AdRenderer.render("AD-1", ticker)
        assertTrue(p.contains("class=\"mgtik-main mgtik-popup\"") && !p.contains("class=\"mgtik-main mgtik-ticker\"") && !p.contains("class=\"mgtik-track\""))
        assertTrue(t.contains("class=\"mgtik-main mgtik-ticker\"") && t.contains("class=\"mgtik-track\"") && !t.contains("class=\"mgtik-main mgtik-popup\""))
        assertTrue(AdRenderer.render("AD-1", AdSpec(kind = AdKind.ALERT, content = AdContent(title = "a"))).contains("role=\"status\""))
        assertTrue(AdRenderer.render("AD-1", AdTemplates.find("builtin.static_card")!!.spec).contains("position:relative;margin:16px auto"))
    }

    @Test fun `close button variants`() {
        assertTrue(AdRenderer.render("A", popup).contains("data-a=\"X\"") )
        assertFalse(AdRenderer.render("A", popup.copy(behavior = popup.behavior.copy(closeButton = CloseButton.HIDDEN))).contains("class=\"mgtik-x\""))
        assertTrue(AdRenderer.render("A", popup.copy(behavior = popup.behavior.copy(closeButton = CloseButton.DELAYED))).contains("class=\"mgtik-x\" data-a=\"X\" aria-label=\"close\" disabled"))
        val hide = AdRenderer.render("A", ticker.copy(actions = listOf(AdAction("a1", AdActionType.HIDE, "", hideMinutes = 90))))
        assertTrue(hide.contains("data-a=\"HIDE\" data-min=\"90\""))
    }

    @Test fun `ticker direction position and static mode`() {
        val rtl = AdRenderer.render("A", ticker.copy(placement = AdPlacement.BOTTOM))
        assertTrue(rtl.contains("to{transform:translateX(-100%)}") && rtl.contains("bottom:0"))
        assertTrue(AdRenderer.render("A", ticker.copy(behavior = AdBehavior(marquee = AdMarquee(direction = TickerDirection.LEFT_TO_RIGHT)))).contains("from{transform:translateX(-100%)}"))
        val st = AdRenderer.render("A", ticker.copy(content = AdContent(messages = listOf("1", "2")), behavior = AdBehavior(marquee = AdMarquee(animated = false))))
        assertFalse(st.contains("@keyframes")); assertEquals(2, Regex("class=\"mgtik-msg").findAll(st).count())
    }

    @Test fun `preview page is the real runtime on a mock login and null when invalid`() {
        val h = AdPreview.page(popup)!!
        assertTrue(h.contains("name=\"login\"") && h.contains("mgtik-ad-PREVIEW") && h.contains("&quot;pv&quot;:1"))
        assertNull(AdPreview.page(popup.copy(content = AdContent())))
        AdTemplates.builtIn().forEach { assertNotNull(it.id, AdPreview.page(it)) }
    }

    // ───────── JSON ─────────
    @Test fun `json roundtrip is lossless for every template and a fully loaded spec`() {
        AdTemplates.builtIn(TemplateTexts.EN).forEach { assertEquals(it.id, it.spec, AdSpecJson.decode(AdSpecJson.encode(it.spec))) }
        val full = popup.copy(
            placement = AdPlacement.BOTTOM, content = AdContent("t", "x", "https://a.test/i.png", AdIcon.GIFT, "det", listOf("m")),
            appearance = AdAppearance(gradientTo = "#000000", fontFamily = AdFont.MONO, align = AdAlign.END, shadow = false),
            actions = listOf(AdAction("a1", AdActionType.WHATSAPP, "w", AdActionLook.LINK, phone = "+1234567", message = "hi", hideMinutes = 5, closeAfter = true, newTab = false, revealAfterSeconds = 4)),
            behavior = AdBehavior(3, 20, true, false, CloseButton.DELAYED, 7, false, false, AdAnim.ZOOM, AdAnim.SLIDE, 500, true,
                AdMarquee(false, TickerDirection.LEFT_TO_RIGHT, TickerSpeed.SLOW, 3, false)),
            rules = AdDisplayRules(AdFrequency.INTERVAL, 90, 4, AdReappear(ReappearTrigger.IDLE, 120, 5),
                AdSchedule(10L, 20L, 21, 60, 120), AdAudience.MOBILE, 2, 9), templateId = "tpl-1"
        )
        assertEquals(full, AdSpecJson.decode(AdSpecJson.encode(full)))
    }

    @Test fun `decode is tolerant to unknown enums and missing keys but not to garbage`() {
        val j = AdSpecJson.encode(popup).replace("\"FADE\"", "\"WARP\"").replace("\"CENTER\"", "\"MOON\"")
        val d = AdSpecJson.decode(j)!!
        assertEquals(AdAnim.FADE, d.behavior.enter); assertEquals(AdPlacement.CENTER, d.placement)
        assertEquals(popup.kind, AdSpecJson.decode("""{"v":2,"kind":"POPUP"}""")!!.kind)
        assertNull(AdSpecJson.decode("not json")); assertNull(AdSpecJson.decode("""{"v":2,"kind":"NOPE"}""")); assertNull(AdSpecJson.decode("{}"))
    }

    @Test fun `legacy records are upgraded and an old popup plus ticker becomes two ads`() {
        val legacy = """{"popup":{"title":"T","text":"X","imageUrl":null,"buttonText":"Go","buttonUrl":"https://a.test","frequency":"ONCE_PER_DAY","delaySeconds":3,"layout":"BOTTOM",
            "style":{"backgroundColor":"#112233","titleSize":22}},
            "ticker":{"text":"news","direction":"LEFT_TO_RIGHT","speed":"FAST","position":"BOTTOM","pauseOnHover":false,"animated":true,"linkUrl":"https://b.test"}}"""
        assertTrue(AdLegacy.isLegacy(legacy)); assertFalse(AdLegacy.isLegacy(AdSpecJson.encode(popup)))
        assertNull(AdSpecJson.decode(legacy))
        val up = AdLegacy.upgrade(legacy)
        assertEquals(listOf("", "-T"), up.map { it.suffix })
        val p = up[0].spec; val t = up[1].spec
        assertEquals(AdKind.POPUP, p.kind); assertEquals(AdPlacement.BOTTOM, p.placement); assertEquals("#112233", p.appearance.backgroundColor); assertEquals(22, p.appearance.titleSize)
        assertEquals(AdFrequency.INTERVAL, p.rules.frequency); assertEquals(1440, p.rules.intervalMinutes); assertEquals(3, p.behavior.showDelaySeconds)
        assertEquals(AdActionType.LINK, p.actions.single().type); assertEquals("Go", p.actions.single().label); assertEquals(CloseButton.SHOW, p.behavior.closeButton)
        assertEquals(AdKind.TICKER, t.kind); assertEquals(AdPlacement.BOTTOM, t.placement); assertEquals(listOf("news"), t.content.messages)
        assertEquals(TickerDirection.LEFT_TO_RIGHT, t.behavior.marquee.direction); assertFalse(t.behavior.pauseOnHover)
        assertEquals("https://b.test", t.actions.single().url)
        up.forEach { assertEquals(emptyList<Issue>(), issues(it.spec)) }
        assertEquals(p, AdSpecJson.decodeAny(legacy))
    }
}
