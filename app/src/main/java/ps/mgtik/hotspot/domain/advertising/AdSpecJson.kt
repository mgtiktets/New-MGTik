package ps.mgtik.hotspot.domain.advertising

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * تسلسل [AdSpec] للتخزين المحلي (بلا انعكاس). الإصدار الحالي v=2.
 * decode متسامح: حقل ناقص ⇒ قيمته الافتراضية، وقيمة enum غير معروفة (من إصدار أحدث مثلاً) ⇒ الافتراضية، بدل إسقاط السجل كله.
 * decode يعيد null فقط لنص تالف أو بلا النوع (kind). النصوص القديمة (popup/ticker قبل إعادة التصميم) تُقرأ عبر [AdLegacy].
 */
object AdSpecJson {
    const val VERSION = 2

    fun encode(s: AdSpec): String = buildJsonObject {
        put("v", VERSION)
        put("templateId", s.templateId)
        put("kind", s.kind.name)
        put("placement", s.placement.name)
        put("content", buildJsonObject {
            val c = s.content
            put("title", c.title); put("text", c.text); put("imageUrl", c.imageUrl); put("icon", c.icon.name); put("details", c.details)
            put("messages", buildJsonArray { c.messages.forEach { add(JsonPrimitive(it)) } })
        })
        put("appearance", buildJsonObject {
            val a = s.appearance
            put("backgroundColor", a.backgroundColor); put("gradientTo", a.gradientTo); put("gradientAngle", a.gradientAngle)
            put("backgroundOpacity", a.backgroundOpacity); put("titleColor", a.titleColor); put("textColor", a.textColor)
            put("borderColor", a.borderColor); put("borderWidth", a.borderWidth); put("borderRadius", a.borderRadius)
            put("fontFamily", a.fontFamily.name); put("titleSize", a.titleSize); put("textSize", a.textSize); put("titleBold", a.titleBold)
            put("align", a.align.name); put("maxWidth", a.maxWidth); put("padding", a.padding); put("shadow", a.shadow)
            put("overlayColor", a.overlayColor); put("overlayOpacity", a.overlayOpacity)
            put("buttonColor", a.buttonColor); put("buttonTextColor", a.buttonTextColor); put("buttonRadius", a.buttonRadius)
            put("barHeight", a.barHeight)
        })
        put("actions", buildJsonArray {
            s.actions.forEach { a ->
                add(buildJsonObject {
                    put("id", a.id); put("type", a.type.name); put("label", a.label); put("look", a.look.name)
                    put("url", a.url); put("phone", a.phone); put("message", a.message)
                    put("hideMinutes", a.hideMinutes); put("closeAfter", a.closeAfter); put("newTab", a.newTab)
                    put("revealAfterSeconds", a.revealAfterSeconds)
                })
            }
        })
        put("behavior", buildJsonObject {
            val b = s.behavior
            put("showDelaySeconds", b.showDelaySeconds); put("autoCloseSeconds", b.autoCloseSeconds); put("showCountdown", b.showCountdown)
            put("pauseOnHover", b.pauseOnHover); put("closeButton", b.closeButton.name); put("closeRevealSeconds", b.closeRevealSeconds)
            put("closeOnBackdrop", b.closeOnBackdrop); put("closeOnEscape", b.closeOnEscape)
            put("enter", b.enter.name); put("exit", b.exit.name); put("animationMs", b.animationMs); put("clickableBody", b.clickableBody)
            put("marquee", buildJsonObject {
                val m = b.marquee
                put("animated", m.animated); put("direction", m.direction.name); put("speed", m.speed.name)
                put("loops", m.loops); put("pauseButton", m.pauseButton)
            })
        })
        put("rules", buildJsonObject {
            val r = s.rules
            put("frequency", r.frequency.name); put("intervalMinutes", r.intervalMinutes); put("maxTotalViews", r.maxTotalViews)
            put("audience", r.audience.name); put("priority", r.priority); put("resetToken", r.resetToken)
            put("reappear", buildJsonObject {
                put("trigger", r.reappear.trigger.name); put("afterSeconds", r.reappear.afterSeconds); put("maxTimes", r.reappear.maxTimes)
            })
            put("schedule", buildJsonObject {
                val sc = r.schedule
                put("startAtMs", sc.startAtMs); put("endAtMs", sc.endAtMs); put("daysMask", sc.daysMask)
                put("fromMinute", sc.fromMinute); put("toMinute", sc.toMinute)
            })
        })
    }.toString()

    /** يقبل v2 فقط؛ النص القديم يُرجِع null هنا (استعمل [AdLegacy.upgrade] عند الحاجة أو [decodeAny]). */
    fun decode(s: String): AdSpec? = try {
        val o = Json.parseToJsonElement(s).jsonObject
        if (o["v"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() != VERSION) null else decodeObject(o)
    } catch (e: Exception) { null }

    /** v2 أو نص قديم (يُحوَّل إلى الإعلان الأول منه). */
    fun decodeAny(s: String): AdSpec? = decode(s) ?: AdLegacy.upgrade(s).firstOrNull()?.spec

    internal fun decodeObject(o: JsonObject): AdSpec? {
        val kind = o.enumOrNull<AdKind>("kind") ?: return null
        val co = o.obj("content")
        val ao = o.obj("appearance")
        val bo = o.obj("behavior")
        val ro = o.obj("rules")
        val dc = AdContent(); val da = AdAppearance(); val db = AdBehavior(); val dr = AdDisplayRules()
        val dm = AdMarquee()
        val content = AdContent(
            title = co.str("title") ?: dc.title, text = co.str("text") ?: dc.text, imageUrl = co.str("imageUrl"),
            icon = co.enumOr("icon", dc.icon), details = co.str("details") ?: dc.details,
            messages = (co["messages"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: dc.messages
        )
        val appearance = AdAppearance(
            backgroundColor = ao.str("backgroundColor") ?: da.backgroundColor, gradientTo = ao.str("gradientTo"),
            gradientAngle = ao.int("gradientAngle") ?: da.gradientAngle, backgroundOpacity = ao.int("backgroundOpacity") ?: da.backgroundOpacity,
            titleColor = ao.str("titleColor") ?: da.titleColor, textColor = ao.str("textColor") ?: da.textColor,
            borderColor = ao.str("borderColor") ?: da.borderColor, borderWidth = ao.int("borderWidth") ?: da.borderWidth,
            borderRadius = ao.int("borderRadius") ?: da.borderRadius, fontFamily = ao.enumOr("fontFamily", da.fontFamily),
            titleSize = ao.int("titleSize") ?: da.titleSize, textSize = ao.int("textSize") ?: da.textSize,
            titleBold = ao.bool("titleBold") ?: da.titleBold, align = ao.enumOr("align", da.align),
            maxWidth = ao.int("maxWidth") ?: da.maxWidth, padding = ao.int("padding") ?: da.padding, shadow = ao.bool("shadow") ?: da.shadow,
            overlayColor = ao.str("overlayColor") ?: da.overlayColor, overlayOpacity = ao.int("overlayOpacity") ?: da.overlayOpacity,
            buttonColor = ao.str("buttonColor") ?: da.buttonColor, buttonTextColor = ao.str("buttonTextColor") ?: da.buttonTextColor,
            buttonRadius = ao.int("buttonRadius") ?: da.buttonRadius, barHeight = ao.int("barHeight") ?: da.barHeight
        )
        val actions = (o["actions"] as? JsonArray)?.mapNotNull { e ->
            val a = e as? JsonObject ?: return@mapNotNull null
            val type = a.enumOrNull<AdActionType>("type") ?: return@mapNotNull null
            AdAction(
                id = a.str("id") ?: return@mapNotNull null, type = type, label = a.str("label").orEmpty(),
                look = a.enumOr("look", AdActionLook.PRIMARY), url = a.str("url"), phone = a.str("phone"), message = a.str("message"),
                hideMinutes = a.int("hideMinutes") ?: 0, closeAfter = a.bool("closeAfter") ?: false, newTab = a.bool("newTab") ?: true,
                revealAfterSeconds = a.int("revealAfterSeconds") ?: 0
            )
        } ?: emptyList()
        val mo = bo.obj("marquee")
        val behavior = AdBehavior(
            showDelaySeconds = bo.int("showDelaySeconds") ?: db.showDelaySeconds, autoCloseSeconds = bo.int("autoCloseSeconds") ?: db.autoCloseSeconds,
            showCountdown = bo.bool("showCountdown") ?: db.showCountdown, pauseOnHover = bo.bool("pauseOnHover") ?: db.pauseOnHover,
            closeButton = bo.enumOr("closeButton", db.closeButton), closeRevealSeconds = bo.int("closeRevealSeconds") ?: db.closeRevealSeconds,
            closeOnBackdrop = bo.bool("closeOnBackdrop") ?: db.closeOnBackdrop, closeOnEscape = bo.bool("closeOnEscape") ?: db.closeOnEscape,
            enter = bo.enumOr("enter", db.enter), exit = bo.enumOr("exit", db.exit), animationMs = bo.int("animationMs") ?: db.animationMs,
            clickableBody = bo.bool("clickableBody") ?: db.clickableBody,
            marquee = AdMarquee(
                animated = mo.bool("animated") ?: dm.animated, direction = mo.enumOr("direction", dm.direction), speed = mo.enumOr("speed", dm.speed),
                loops = mo.int("loops") ?: dm.loops, pauseButton = mo.bool("pauseButton") ?: dm.pauseButton
            )
        )
        val rao = ro.obj("reappear")
        val sco = ro.obj("schedule")
        val dsc = AdSchedule()
        val rules = AdDisplayRules(
            frequency = ro.enumOr("frequency", dr.frequency), intervalMinutes = ro.int("intervalMinutes") ?: dr.intervalMinutes,
            maxTotalViews = ro.int("maxTotalViews") ?: dr.maxTotalViews,
            reappear = AdReappear(
                trigger = rao.enumOr("trigger", dr.reappear.trigger), afterSeconds = rao.int("afterSeconds") ?: dr.reappear.afterSeconds,
                maxTimes = rao.int("maxTimes") ?: dr.reappear.maxTimes
            ),
            schedule = AdSchedule(
                startAtMs = sco.long("startAtMs"), endAtMs = sco.long("endAtMs"), daysMask = sco.int("daysMask") ?: dsc.daysMask,
                fromMinute = sco.int("fromMinute") ?: dsc.fromMinute, toMinute = sco.int("toMinute") ?: dsc.toMinute
            ),
            audience = ro.enumOr("audience", dr.audience), priority = ro.int("priority") ?: dr.priority, resetToken = ro.int("resetToken") ?: dr.resetToken
        )
        return AdSpec(
            templateId = o.str("templateId"), kind = kind, placement = o.enumOr("placement", kind.defaultPlacement),
            content = content, appearance = appearance, actions = actions, behavior = behavior, rules = rules
        )
    }

    // ── مساعدات القراءة المتسامحة ──
    private val EMPTY = JsonObject(emptyMap())
    private fun JsonObject.obj(k: String): JsonObject = this[k] as? JsonObject ?: EMPTY
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
    private inline fun <reified E : Enum<E>> JsonObject.enumOrNull(k: String): E? =
        str(k)?.let { n -> enumValues<E>().firstOrNull { it.name == n } }
    private inline fun <reified E : Enum<E>> JsonObject.enumOr(k: String, d: E): E = enumOrNull<E>(k) ?: d
}

/**
 * قراءة إعدادات ما قبل إعادة التصميم ({popup?, ticker?} بلا حقل v) وتحويلها إلى [AdSpec].
 * إعلان قديم يجمع النافذة والشريط يُنتج مواصفتين (الأولى النافذة، والثانية الشريط): الإعلان الجديد نوع واحد.
 */
object AdLegacy {
    class Upgraded(val suffix: String, val spec: AdSpec)

    fun isLegacy(s: String): Boolean = try {
        val o = Json.parseToJsonElement(s).jsonObject
        o["v"] == null && (o["popup"] != null || o["ticker"] != null)
    } catch (e: Exception) { false }

    fun upgrade(s: String): List<Upgraded> = try {
        val root = Json.parseToJsonElement(s).jsonObject
        val out = mutableListOf<Upgraded>()
        root["popup"]?.jsonObject?.let { out += Upgraded("", popup(it)) }
        root["ticker"]?.jsonObject?.let { out += Upgraded(if (out.isEmpty()) "" else "-T", ticker(it)) }
        out
    } catch (e: Exception) { emptyList() }

    private fun JsonObject.s(k: String): String? = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.i(k: String): Int? = this[k]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
    private fun JsonObject.b(k: String): Boolean? = this[k]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
    private inline fun <reified E : Enum<E>> JsonObject.e(k: String, d: E): E = s(k)?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: d

    private fun popup(o: JsonObject): AdSpec {
        val st = o["style"]?.jsonObject ?: JsonObject(emptyMap())
        val d = AdAppearance()
        val layout = o.s("layout")?.let { n -> AdPlacement.values().firstOrNull { it.name == n } }?.takeIf { it in AdKind.POPUP.placements } ?: AdPlacement.CENTER
        val btnText = o.s("buttonText")?.trim().orEmpty()
        val btnUrl = o.s("buttonUrl")?.trim().orEmpty()
        val freq = when (o.s("frequency")) {
            "ALWAYS" -> AdFrequency.EVERY_VISIT
            "ONCE_PER_DAY" -> AdFrequency.INTERVAL
            else -> AdFrequency.PER_SESSION
        }
        val slides = layout == AdPlacement.TOP || layout == AdPlacement.BOTTOM
        return AdSpec(
            kind = AdKind.POPUP, placement = layout,
            content = AdContent(title = o.s("title").orEmpty(), text = o.s("text").orEmpty(), imageUrl = o.s("imageUrl")),
            appearance = AdAppearance(
                backgroundColor = st.s("backgroundColor") ?: d.backgroundColor, gradientTo = st.s("gradientTo"),
                gradientAngle = st.i("gradientAngle") ?: d.gradientAngle, backgroundOpacity = st.i("backgroundOpacity") ?: d.backgroundOpacity,
                titleColor = st.s("titleColor") ?: d.titleColor, textColor = st.s("textColor") ?: d.textColor,
                overlayColor = st.s("overlayColor") ?: d.overlayColor, overlayOpacity = st.i("overlayOpacity") ?: d.overlayOpacity,
                borderColor = st.s("borderColor") ?: d.borderColor, borderWidth = st.i("borderWidth") ?: d.borderWidth,
                borderRadius = st.i("borderRadius") ?: d.borderRadius, fontFamily = st.e("fontFamily", d.fontFamily),
                titleSize = st.i("titleSize") ?: d.titleSize, textSize = st.i("textSize") ?: d.textSize,
                titleBold = st.b("titleBold") ?: d.titleBold, align = st.e("align", d.align), maxWidth = st.i("maxWidth") ?: d.maxWidth,
                padding = st.i("padding") ?: d.padding, shadow = st.b("shadow") ?: d.shadow,
                buttonColor = st.s("buttonColor") ?: d.buttonColor, buttonTextColor = st.s("buttonTextColor") ?: d.buttonTextColor,
                buttonRadius = st.i("buttonRadius") ?: d.buttonRadius
            ),
            actions = if (btnText.isNotEmpty() && btnUrl.isNotEmpty()) listOf(AdAction("a1", AdActionType.LINK, btnText, url = btnUrl)) else emptyList(),
            behavior = AdBehavior(
                showDelaySeconds = o.i("delaySeconds") ?: 1, closeButton = CloseButton.SHOW,
                enter = if (slides) AdAnim.SLIDE else AdAnim.NONE, exit = AdAnim.NONE, animationMs = 350
            ),
            rules = AdDisplayRules(frequency = freq, intervalMinutes = 1440)
        )
    }

    private fun ticker(o: JsonObject): AdSpec {
        val st = o["style"]?.jsonObject ?: JsonObject(emptyMap())
        val d = AdAppearance(backgroundColor = "#B71C1C", gradientAngle = 90, textColor = "#FFFFFF", borderColor = "#000000", titleBold = true, textSize = 14)
        val link = o.s("linkUrl")?.trim().orEmpty()
        return AdSpec(
            kind = AdKind.TICKER, placement = if (o.s("position") == "BOTTOM") AdPlacement.BOTTOM else AdPlacement.TOP,
            content = AdContent(messages = listOf(o.s("text").orEmpty())),
            appearance = AdAppearance(
                backgroundColor = st.s("backgroundColor") ?: d.backgroundColor, gradientTo = st.s("gradientTo"),
                gradientAngle = st.i("gradientAngle") ?: d.gradientAngle, backgroundOpacity = st.i("backgroundOpacity") ?: d.backgroundOpacity,
                textColor = st.s("textColor") ?: d.textColor, fontFamily = st.e("fontFamily", d.fontFamily),
                textSize = (st.i("fontSize") ?: d.textSize).coerceIn(AdLimits.TEXT_SIZE.first, AdLimits.TEXT_SIZE.last),
                titleBold = st.b("bold") ?: d.titleBold, barHeight = st.i("height") ?: d.barHeight,
                borderColor = st.s("borderColor") ?: d.borderColor, borderWidth = st.i("borderWidth") ?: 0, borderRadius = 0
            ),
            actions = if (link.isNotEmpty()) listOf(AdAction("a1", AdActionType.LINK, "", url = link)) else emptyList(),
            behavior = AdBehavior(
                showDelaySeconds = 0, closeButton = CloseButton.SHOW, pauseOnHover = o.b("pauseOnHover") ?: true,
                enter = AdAnim.NONE, exit = AdAnim.NONE,
                marquee = AdMarquee(
                    animated = o.b("animated") ?: true, direction = o.e("direction", TickerDirection.RIGHT_TO_LEFT),
                    speed = o.e("speed", TickerSpeed.NORMAL)
                )
            ),
            rules = AdDisplayRules(frequency = AdFrequency.EVERY_VISIT)
        )
    }
}
