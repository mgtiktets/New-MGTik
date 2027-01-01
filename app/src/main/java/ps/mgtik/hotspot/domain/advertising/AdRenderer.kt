package ps.mgtik.hotspot.domain.advertising

import java.net.URLEncoder
import java.util.Locale

/**
 * AdRenderer - يولّد محتوى الـ Block (HTML+CSS+JS) من [AdSpec] معزولاً عن الصفحة المضيفة:
 *  - كل محددات CSS تبدأ بـ #mgtik-ad-ID، ولا نمسّ body/html ولا أي عنصر خارج الحاوية؛
 *  - السكربت ([AdRuntime]) IIFE بلا متغيرات عامة ولا بيانات مستخدم، ومغلّف بـ try/catch فلا يكسر سكربت Login؛
 *  - لا نستعمل علامة الدولار إطلاقاً (RouterOS يستبدل صيغة $(...) في ملفات Hotspot)، ويُهرَّب أي $ في نصوص المستخدم؛
 *  - بلا Form وأزرارنا type=button فلا تُرسل نموذج الدخول؛
 *  - قيم التصميم لا تدخل CSS إلا بعد تحقق: ألوان #RRGGBB فقط وأرقام مقيّدة بنطاق وقوائم enum ثابتة (حتى لو مُرّرت قيمة غير صالحة تُستبدل بالافتراضية)؛
 *  - إعدادات السكربت أرقام وقوائم ثابتة فقط في سمة data-cfg؛ نصوص المستخدم لا تصل إليها.
 * يفترض أن [AdValidator.validate] أعادت قائمة فارغة. [preview] = true يجعل السكربت يتجاوز شروط العرض ولا يحفظ شيئاً (للمعاينة فقط).
 */
object AdRenderer {
    private fun col(c: String?, d: String): String = if (AdValidator.isColor(c)) c!! else d
    private fun num(v: Int, r: IntRange): Int = v.coerceIn(r.first, r.last)

    private fun rgba(hex: String, pct: Int): String {
        val r = hex.substring(1, 3).toInt(16); val g = hex.substring(3, 5).toInt(16); val b = hex.substring(5, 7).toInt(16)
        return "rgba(" + r + "," + g + "," + b + "," + String.format(Locale.US, "%.2f", pct / 100.0) + ")"
    }

    /** لون صلب أو بشفافية أو تدرج بحسب الإعدادات. */
    private fun fill(c1: String, c2: String?, angle: Int, pct: Int): String {
        fun one(c: String) = if (pct >= 100) c else rgba(c, pct)
        return if (c2 == null) one(c1) else "linear-gradient(" + angle + "deg," + one(c1) + "," + one(c2) + ")"
    }

    fun render(id: String, spec: AdSpec, preview: Boolean = false): String {
        require(AdBlockCodec.isValidId(id)) { "invalid ad id" }
        val root = "mgtik-ad-" + id
        val sel = "#" + root
        val css = mutableListOf<String>()
        css.add(sel + " *{box-sizing:border-box}")
        val html = mutableListOf<String>()
        when (spec.kind) {
            AdKind.POPUP -> popup(sel, spec, css, html)
            AdKind.TICKER -> ticker(sel, id, spec, css, html)
            AdKind.ALERT, AdKind.STATIC -> card(sel, spec, css, html)
        }
        common(sel, spec, css)
        val lines = mutableListOf<String>()
        lines.add("<div id=\"" + root + "\" class=\"mgtik-ad\" data-cfg=\"" + esc(config(spec, preview)) + "\">")
        lines.add("<style>")
        lines.addAll(css)
        lines.add("</style>")
        lines.addAll(html)
        lines.add("<script>")
        lines.add(AdRuntime.script(id))
        lines.add("</script>")
        lines.add("</div>")
        return lines.joinToString("\n")
    }

    // ───────────── إعدادات السكربت (أرقام وقوائم ثابتة فقط) ─────────────
    private fun config(spec: AdSpec, preview: Boolean): String {
        val b = spec.behavior
        val r = spec.rules
        val sc = r.schedule
        fun s(k: String, v: String) = "\"" + k + "\":\"" + v + "\""
        fun n(k: String, v: Int) = "\"" + k + "\":" + v
        fun f(k: String, v: Boolean) = n(k, if (v) 1 else 0)
        val noMotion = b.enter == AdAnim.NONE && b.exit == AdAnim.NONE
        val reappear = "{" + s("t", r.reappear.trigger.name) + "," + n("s", num(r.reappear.afterSeconds, AdLimits.REAPPEAR_SECONDS)) + "," +
            n("m", num(r.reappear.maxTimes, AdLimits.REAPPEAR_TIMES)) + "}"
        val schedule = if (sc.isUnrestricted) "null" else
            "{\"s\":" + (sc.startAtMs ?: 0L) + ",\"e\":" + (sc.endAtMs ?: 0L) + "," + n("dm", num(sc.daysMask, 1..AdSchedule.ALL_DAYS)) + "," +
                n("f", num(sc.fromMinute, AdLimits.TIME_OF_DAY)) + "," + n("t", num(sc.toMinute, AdLimits.TIME_OF_DAY)) + "}"
        return listOf(
            s("k", spec.kind.name), s("p", spec.placement.name),
            n("d", num(b.showDelaySeconds, AdLimits.SHOW_DELAY)), n("ac", num(b.autoCloseSeconds, AdLimits.AUTO_CLOSE)),
            f("cd", b.showCountdown), f("ph", b.pauseOnHover),
            s("cb", b.closeButton.name), n("cr", num(b.closeRevealSeconds, AdLimits.CLOSE_REVEAL)),
            f("bd", b.closeOnBackdrop), f("es", b.closeOnEscape),
            n("am", if (noMotion) 0 else num(b.animationMs, AdLimits.ANIM_MS)),
            f("cl", b.clickableBody), n("lp", num(b.marquee.loops, AdLimits.TICKER_LOOPS)), f("an", b.marquee.animated),
            s("fr", r.frequency.name), n("iv", num(r.intervalMinutes, AdLimits.INTERVAL_MIN)), n("mx", num(r.maxTotalViews, AdLimits.MAX_TOTAL_VIEWS)),
            n("tok", num(r.resetToken, AdLimits.RESET_TOKEN)),
            "\"ra\":" + reappear, "\"sc\":" + schedule,
            s("au", r.audience.name), n("pr", num(r.priority, AdLimits.PRIORITY)), f("pv", preview)
        ).joinToString(",", "{", "}")
    }

    // ───────────── CSS المشترك: الحركة، الأزرار، التفاصيل، العدّاد ─────────────
    private fun animState(a: AdAnim, p: AdPlacement): String = when (a) {
        AdAnim.NONE -> ""
        AdAnim.FADE -> "opacity:0"
        AdAnim.ZOOM -> "opacity:0;transform:scale(.9)"
        AdAnim.SLIDE -> "opacity:0;transform:translateY(" + when (p) {
            AdPlacement.TOP, AdPlacement.TOP_LEFT, AdPlacement.TOP_RIGHT -> "-48px"
            AdPlacement.BOTTOM, AdPlacement.BOTTOM_LEFT, AdPlacement.BOTTOM_RIGHT -> "48px"
            AdPlacement.INLINE -> "12px"
            else -> "28px"
        } + ")"
    }

    private fun common(sel: String, spec: AdSpec, css: MutableList<String>) {
        val a = spec.appearance
        val b = spec.behavior
        val ms = num(b.animationMs, AdLimits.ANIM_MS)
        val target = if (spec.kind == AdKind.POPUP) ".mgtik-box" else ""
        if (spec.kind == AdKind.POPUP) {
            // الطبقة المعتمة تتلاشى فقط، والصندوق يتحرك بحسب الحركة المختارة
            css.add(sel + " .mgtik-main{transition:opacity " + ms + "ms ease}")
            if (b.enter != AdAnim.NONE) css.add(sel + " .mgtik-main.mgtik-pre{opacity:0}")
            if (b.exit != AdAnim.NONE) css.add(sel + " .mgtik-main.mgtik-out{opacity:0}")
        }
        css.add(sel + " .mgtik-main" + target + "{transition:opacity " + ms + "ms ease,transform " + ms + "ms ease}")
        animState(b.enter, spec.placement).takeIf { it.isNotEmpty() }?.let { css.add(sel + " .mgtik-main.mgtik-pre" + target + "{" + it + "}") }
        animState(b.exit, spec.placement).takeIf { it.isNotEmpty() }?.let { css.add(sel + " .mgtik-main.mgtik-out" + target + "{" + it + "}") }
        css.add("@media (prefers-reduced-motion:reduce){" + sel + " .mgtik-main," + sel + " .mgtik-box{transition:none!important}}")

        val btn = col(a.buttonColor, "#1565C0")
        val btnText = col(a.buttonTextColor, "#FFFFFF")
        val br = num(a.buttonRadius, AdLimits.RADIUS)
        css.add(sel + " .mgtik-acts{display:flex;flex-wrap:wrap;gap:8px;justify-content:" +
            when (a.align) { AdAlign.START -> "flex-start"; AdAlign.CENTER -> "center"; AdAlign.END -> "flex-end" } + "}")
        css.add(sel + " .mgtik-btn{display:inline-block;padding:10px 22px;border-radius:" + br + "px;text-decoration:none;font:inherit;font-weight:700;cursor:pointer;line-height:1.3;border:2px solid " + btn + "}")
        css.add(sel + " .mgtik-p{background:" + btn + ";color:" + btnText + "}")
        css.add(sel + " .mgtik-s{background:transparent;color:" + btn + "}")
        css.add(sel + " .mgtik-l{background:transparent;color:" + btn + ";border-color:transparent;text-decoration:underline;padding:10px 8px}")
        css.add(sel + " .mgtik-details{display:none;margin:0 0 14px;padding:10px;border-radius:8px;background:rgba(0,0,0,.06);font-size:" +
            (num(a.textSize, AdLimits.TEXT_SIZE) - 1).coerceAtLeast(10) + "px;line-height:1.6;text-align:start}")
        css.add(sel + " .mgtik-more .mgtik-details{display:block}")
        css.add(sel + " .mgtik-count{position:absolute;top:8px;right:12px;min-width:22px;height:22px;line-height:22px;text-align:center;font-size:12px;border-radius:11px;background:rgba(0,0,0,.35);color:#fff;pointer-events:none}")
        css.add(sel + " .mgtik-bar{position:absolute;left:0;bottom:0;height:3px;width:100%;background:" + btn + ";transition:width 1s linear;pointer-events:none}")
    }

    // ───────────── المحتوى المشترك ─────────────
    private fun head(spec: AdSpec, html: MutableList<String>, showImage: Boolean = true) {
        val c = spec.content
        val img = c.imageUrl?.trim().orEmpty()
        if (showImage && img.isNotEmpty()) html.add("<img class=\"mgtik-img\" alt=\"\" src=\"" + esc(img) + "\">")
        if (c.icon != AdIcon.NONE) html.add("<span class=\"mgtik-icon\">" + c.icon.entity + "</span>")
        if (c.title.isNotBlank()) html.add("<h3 class=\"mgtik-title\">" + escMultiline(c.title) + "</h3>")
        if (c.text.isNotBlank()) html.add("<p class=\"mgtik-text\">" + escMultiline(c.text) + "</p>")
        if (spec.actions.any { it.type == AdActionType.LEARN_MORE && it.url.isNullOrBlank() } && c.details.isNotBlank())
            html.add("<div class=\"mgtik-details\">" + escMultiline(c.details) + "</div>")
    }

    private fun href(a: AdAction): String = when (a.type) {
        AdActionType.CALL -> "tel:" + a.phone!!.trim()
        AdActionType.WHATSAPP -> {
            val msg = a.message?.trim().orEmpty()
            "https://wa.me/" + a.phone!!.trim().removePrefix("+") +
                (if (msg.isNotEmpty()) "?text=" + URLEncoder.encode(msg, "UTF-8").replace("+", "%20") else "")
        }
        else -> a.url!!.trim()
    }

    private fun actions(spec: AdSpec, html: MutableList<String>) {
        if (spec.actions.isEmpty()) return
        html.add("<div class=\"mgtik-acts\">")
        for (a in spec.actions) {
            val look = when (a.look) { AdActionLook.PRIMARY -> "mgtik-p"; AdActionLook.SECONDARY -> "mgtik-s"; AdActionLook.LINK -> "mgtik-l" }
            val reveal = if (a.revealAfterSeconds > 0) " data-after=\"" + num(a.revealAfterSeconds, AdLimits.ACTION_REVEAL) + "\" style=\"display:none\"" else ""
            val label = esc(a.label.trim())
            val cls = "mgtik-btn " + look
            html.add(
                when {
                    a.isNavigation -> "<a class=\"" + cls + "\" data-a=\"NAV\" data-then=\"" + (if (a.closeAfter) "1" else "0") + "\"" + reveal +
                        " href=\"" + esc(href(a)) + "\"" + (if (a.newTab && a.type != AdActionType.CALL) " target=\"_blank\" rel=\"noopener noreferrer\"" else "") + ">" + label + "</a>"
                    a.type == AdActionType.CLOSE -> "<button type=\"button\" class=\"" + cls + "\" data-a=\"CLOSE\"" + reveal + ">" + label + "</button>"
                    a.type == AdActionType.HIDE -> "<button type=\"button\" class=\"" + cls + "\" data-a=\"HIDE\" data-min=\"" + num(a.hideMinutes, AdLimits.HIDE_MINUTES) + "\"" + reveal + ">" + label + "</button>"
                    else -> "<button type=\"button\" class=\"" + cls + "\" data-a=\"MORE\"" + reveal + ">" + label + "</button>"
                }
            )
        }
        html.add("</div>")
    }

    private fun extras(spec: AdSpec, html: MutableList<String>) {
        val b = spec.behavior
        if (b.showCountdown && b.autoCloseSeconds > 0) {
            html.add("<span class=\"mgtik-count\"></span>")
            html.add("<span class=\"mgtik-bar\"></span>")
        }
    }

    private fun closeX(spec: AdSpec, html: MutableList<String>) {
        val b = spec.behavior
        if (b.closeButton == CloseButton.HIDDEN) return
        html.add("<button type=\"button\" class=\"mgtik-x\" data-a=\"X\" aria-label=\"close\"" + (if (b.closeButton == CloseButton.DELAYED) " disabled" else "") + ">" +
            (if (b.closeButton == CloseButton.DELAYED) "" else "&times;") + "</button>")
    }

    private fun fillOf(a: AdAppearance) =
        fill(col(a.backgroundColor, "#FFFFFF"), a.gradientTo?.let { col(it, col(a.backgroundColor, "#FFFFFF")) }, num(a.gradientAngle, AdLimits.GRADIENT_ANGLE), num(a.backgroundOpacity, AdLimits.BACKGROUND_OPACITY))

    private fun cardBase(a: AdAppearance, full: Boolean, position: String = "position:relative", width: String = "width:100%"): StringBuilder {
        val text = col(a.textColor, "#222222")
        val pad = num(a.padding, AdLimits.PADDING)
        val bw = num(a.borderWidth, AdLimits.BORDER_WIDTH)
        val sb = StringBuilder()
        sb.append(position).append(";background:").append(fillOf(a)).append(";color:").append(text)
            .append(";border-radius:").append(if (full) 0 else num(a.borderRadius, AdLimits.RADIUS)).append("px;").append(width).append(";overflow:auto;padding:")
            .append(pad + 2).append("px ").append(pad).append("px ").append(pad).append("px;text-align:").append(a.align.css)
        if (bw > 0) sb.append(";border:").append(bw).append("px solid ").append(col(a.borderColor, "#CCCCCC"))
        if (a.shadow && !full) sb.append(";box-shadow:0 10px 40px rgba(0,0,0,.4)")
        return sb
    }

    private fun typeCss(sel: String, a: AdAppearance, css: MutableList<String>) {
        css.add(sel + " .mgtik-title{margin:0 0 10px;font-size:" + num(a.titleSize, AdLimits.TITLE_SIZE) + "px;font-weight:" + (if (a.titleBold) "700" else "400") + ";color:" + col(a.titleColor, "#222222") + "}")
        css.add(sel + " .mgtik-text{margin:0 0 14px;font-size:" + num(a.textSize, AdLimits.TEXT_SIZE) + "px;line-height:1.6}")
        css.add(sel + " .mgtik-img{max-width:100%;height:auto;max-height:50vh;object-fit:contain;border-radius:8px;margin:0 0 12px}")
        css.add(sel + " .mgtik-icon{display:block;font-size:" + (num(a.titleSize, AdLimits.TITLE_SIZE) + 10) + "px;line-height:1;margin:0 0 8px}")
    }

    private fun xCss(sel: String, a: AdAppearance, css: MutableList<String>) {
        css.add(sel + " .mgtik-x{position:absolute;top:6px;left:10px;min-width:32px;height:32px;border:0;border-radius:16px;background:transparent;font-size:28px;line-height:1;cursor:pointer;color:" + col(a.textColor, "#222222") + "}")
        css.add(sel + " .mgtik-x:disabled{font-size:15px;opacity:.6;cursor:default}")
    }

    // ───────────── النافذة المنبثقة ─────────────
    private fun popup(sel: String, spec: AdSpec, css: MutableList<String>, html: MutableList<String>) {
        val a = spec.appearance
        val full = spec.placement == AdPlacement.FULLSCREEN
        val alignItems = when (spec.placement) {
            AdPlacement.TOP -> "flex-start"; AdPlacement.BOTTOM -> "flex-end"; AdPlacement.FULLSCREEN -> "stretch"; else -> "center"
        }
        val box = cardBase(a, full)
        if (full) box.append(";height:100%;display:flex;flex-direction:column;justify-content:center;align-items:")
            .append(when (a.align) { AdAlign.START -> "flex-start"; AdAlign.CENTER -> "center"; AdAlign.END -> "flex-end" })
        else box.append(";max-width:").append(num(a.maxWidth, AdLimits.MAX_WIDTH)).append("px;max-height:85vh")
        css.add(sel + " .mgtik-main{display:none;position:fixed;top:0;right:0;bottom:0;left:0;z-index:2147483001;background:" +
            rgba(col(a.overlayColor, "#000000"), num(a.overlayOpacity, AdLimits.OVERLAY_OPACITY)) + ";align-items:" + alignItems +
            ";justify-content:center;padding:" + (if (full) "0" else "16px") + ";font-family:" + a.fontFamily.css + "}")
        css.add(sel + " .mgtik-box{" + box + "}")
        typeCss(sel, a, css); xCss(sel, a, css)
        html.add("<div class=\"mgtik-main mgtik-popup\" role=\"dialog\" aria-modal=\"true\">")
        html.add("<div class=\"mgtik-box\" dir=\"auto\">")
        closeX(spec, html)
        head(spec, html)
        actions(spec, html)
        extras(spec, html)
        html.add("</div></div>")
    }

    // ───────────── التنبيه واللافتة الثابتة ─────────────
    private fun card(sel: String, spec: AdSpec, css: MutableList<String>, html: MutableList<String>) {
        val a = spec.appearance
        val alert = spec.kind == AdKind.ALERT
        val z = if (alert) 2147482999 else 2147482998
        val maxW = num(a.maxWidth, AdLimits.MAX_WIDTH)
        val bar = spec.placement == AdPlacement.TOP || spec.placement == AdPlacement.BOTTOM
        val pos = StringBuilder()
        when (spec.placement) {
            AdPlacement.INLINE -> pos.append("position:relative;margin:16px auto;max-width:").append(maxW).append("px")
            AdPlacement.TOP -> pos.append("position:fixed;top:").append(if (alert) "12px;left:12px;right:12px;margin:0 auto;max-width:" + maxW.coerceAtLeast(520) + "px" else "0;left:0;right:0")
            AdPlacement.BOTTOM -> pos.append("position:fixed;bottom:").append(if (alert) "12px;left:12px;right:12px;margin:0 auto;max-width:" + maxW.coerceAtLeast(520) + "px" else "0;left:0;right:0")
            AdPlacement.TOP_LEFT -> pos.append("position:fixed;top:12px;left:12px;width:min(").append(maxW).append("px,calc(100vw - 24px))")
            AdPlacement.TOP_RIGHT -> pos.append("position:fixed;top:12px;right:12px;width:min(").append(maxW).append("px,calc(100vw - 24px))")
            AdPlacement.BOTTOM_LEFT -> pos.append("position:fixed;bottom:12px;left:12px;width:min(").append(maxW).append("px,calc(100vw - 24px))")
            else -> pos.append("position:fixed;bottom:12px;right:12px;width:min(").append(maxW).append("px,calc(100vw - 24px))")
        }
        val flat = spec.kind == AdKind.STATIC && bar
        val width = if (spec.placement == AdPlacement.INLINE) "width:100%" else if (spec.placement.isCorner()) "" else "width:auto"
        val body = cardBase(a, flat, pos.toString(), width)
        css.add(sel + " .mgtik-main{display:none;z-index:" + z + ";font-family:" + a.fontFamily.css + ";" + body + "}")
        css.add(sel + " .mgtik-inner{display:flex;gap:12px;align-items:center;justify-content:center;flex-wrap:wrap}")
        css.add(sel + " .mgtik-body{flex:1 1 200px;min-width:0}")
        css.add(sel + " .mgtik-title{margin:0 0 6px}")
        typeCss(sel, a, css)
        css.add(sel + " .mgtik-title{margin:0 0 6px}")
        css.add(sel + " .mgtik-text{margin:0 0 10px}")
        css.add(sel + " .mgtik-img{margin:0}")
        css.add(sel + " .mgtik-icon{margin:0;font-size:" + (num(a.titleSize, AdLimits.TITLE_SIZE) + 8) + "px}")
        css.add(sel + " .mgtik-btn{padding:7px 16px}")
        xCss(sel, a, css)
        if (spec.behavior.clickableBody) css.add(sel + " .mgtik-main{cursor:pointer}")
        html.add("<div class=\"mgtik-main mgtik-card\" role=\"" + (if (alert) "status" else "complementary") + "\" dir=\"auto\">")
        closeX(spec, html)
        val img = spec.content.imageUrl?.trim().orEmpty()
        html.add("<div class=\"mgtik-inner\">")
        if (alert) {
            if (spec.content.icon != AdIcon.NONE) html.add("<span class=\"mgtik-icon\">" + spec.content.icon.entity + "</span>")
            html.add("<div class=\"mgtik-body\">")
            head(spec.copy(content = spec.content.copy(icon = AdIcon.NONE)), html)
            actions(spec, html)
            html.add("</div>")
        } else {
            if (img.isNotEmpty()) html.add("<img class=\"mgtik-img\" alt=\"\" src=\"" + esc(img) + "\">")
            if (spec.content.hasAnyText || spec.actions.isNotEmpty()) {
                html.add("<div class=\"mgtik-body\">")
                head(spec, html, showImage = false)
                actions(spec, html)
                html.add("</div>")
            }
        }
        html.add("</div>")
        extras(spec, html)
        html.add("</div>")
    }

    private fun AdPlacement.isCorner() = this == AdPlacement.TOP_LEFT || this == AdPlacement.TOP_RIGHT || this == AdPlacement.BOTTOM_LEFT || this == AdPlacement.BOTTOM_RIGHT

    // ───────────── الشريط (متحرك أو ثابت) ─────────────
    private fun ticker(sel: String, id: String, spec: AdSpec, css: MutableList<String>, html: MutableList<String>) {
        val a = spec.appearance
        val m = spec.behavior.marquee
        val top = spec.placement == AdPlacement.TOP
        val pos = if (top) "top" else "bottom"
        val edge = if (top) "bottom" else "top"
        val h = num(a.barHeight, AdLimits.BAR_HEIGHT)
        val bw = num(a.borderWidth, AdLimits.BORDER_WIDTH).coerceAtMost(4)
        val kf = if (m.direction == TickerDirection.RIGHT_TO_LEFT) {
            "from{transform:translateX(100vw)}to{transform:translateX(-100%)}"
        } else {
            "from{transform:translateX(-100%)}to{transform:translateX(100vw)}"
        }
        val box = StringBuilder()
        box.append("display:none;position:fixed;left:0;right:0;").append(pos).append(":0;height:").append(h).append("px;overflow:hidden;z-index:2147483000;background:")
            .append(fillOf(a)).append(";color:").append(col(a.textColor, "#FFFFFF")).append(";font:").append(if (a.titleBold) "600" else "400").append(" ")
            .append(num(a.textSize, AdLimits.TEXT_SIZE)).append("px/").append(h - bw).append("px ").append(a.fontFamily.css).append(";direction:ltr")
        if (bw > 0) box.append(";border-").append(edge).append(":").append(bw).append("px solid ").append(col(a.borderColor, "#000000"))
        css.add(sel + " .mgtik-main{" + box + "}")
        if (m.animated) {
            css.add(sel + " .mgtik-track{display:inline-block;white-space:nowrap;padding:0 " + (h + 8) + "px 0 " + (h / 2 + 8) + "px;unicode-bidi:plaintext;animation:mgtik-tick-" + id + " " + m.speed.secondsPerPass + "s linear infinite}")
            css.add("@keyframes mgtik-tick-" + id + "{" + kf + "}")
            css.add(sel + " .mgtik-main.mgtik-paused .mgtik-track{animation-play-state:paused}")
            if (spec.behavior.pauseOnHover) css.add(sel + " .mgtik-main:hover .mgtik-track{animation-play-state:paused}")
        } else {
            css.add(sel + " .mgtik-track{display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;text-align:center;padding:0 " + (h + 8) + "px;unicode-bidi:plaintext}")
            css.add(sel + " .mgtik-msg{display:none}")
            css.add(sel + " .mgtik-msg.mgtik-on{display:inline}")
        }
        css.add(sel + " .mgtik-track a{color:inherit;text-decoration:underline}")
        val btn = "position:absolute;top:0;width:" + h + "px;height:" + h + "px;border:0;background:rgba(0,0,0,.4);color:#fff;cursor:pointer;z-index:2;font-size:12px;padding:0"
        css.add(sel + " .mgtik-pause{right:0;" + btn + "}")
        css.add(sel + " .mgtik-x{left:0;" + btn + ";font-size:18px}")
        css.add(sel + " .mgtik-x:disabled{font-size:13px;cursor:default;opacity:.8}")
        css.add(sel + " .mgtik-count{top:" + ((h - 22) / 2) + "px;right:" + (h + 8) + "px}")
        html.add("<div class=\"mgtik-main mgtik-ticker\" role=\"marquee\">")
        val msgs = spec.content.messages.filter { it.isNotBlank() }
        val inner = if (m.animated) {
            msgs.joinToString("&nbsp;&nbsp;&#8226;&nbsp;&nbsp;") { escMultiline(it).replace("<br>", " ") }
        } else {
            msgs.withIndex().joinToString("") { (i, t) -> "<span class=\"mgtik-msg" + (if (i == 0) " mgtik-on" else "") + "\">" + escMultiline(t).replace("<br>", " ") + "</span>" }
        }
        val nav = spec.actions.firstOrNull { it.isNavigation }
        val linked = if (nav != null) "<a data-a=\"NAV\" data-then=\"" + (if (nav.closeAfter) "1" else "0") + "\" href=\"" + esc(href(nav)) + "\"" +
            (if (nav.newTab && nav.type != AdActionType.CALL) " target=\"_blank\" rel=\"noopener noreferrer\"" else "") + ">" + inner + "</a>" else inner
        html.add("<span class=\"mgtik-track\">" + linked + "</span>")
        if (m.animated && m.pauseButton) html.add("<button type=\"button\" class=\"mgtik-pause\" data-a=\"PAUSE\" aria-label=\"pause\">&#10074;&#10074;</button>")
        val dis = spec.actions.firstOrNull { it.isDismissal }
        if (spec.behavior.closeButton != CloseButton.HIDDEN || dis != null) {
            val delayed = spec.behavior.closeButton == CloseButton.DELAYED
            val da = when {
                dis?.type == AdActionType.HIDE -> "HIDE\" data-min=\"" + num(dis.hideMinutes, AdLimits.HIDE_MINUTES)
                spec.behavior.closeButton != CloseButton.HIDDEN -> "X"
                else -> "CLOSE"
            }
            html.add("<button type=\"button\" class=\"mgtik-x\" data-a=\"" + da + "\" aria-label=\"hide\"" + (if (delayed) " disabled" else "") + ">" + (if (delayed) "" else "&times;") + "</button>")
        }
        extras(spec, html)
        html.add("</div>")
    }

    /** تهريب HTML + تعطيل صيغة RouterOS \$(...) (الدولار يصبح مرجعاً رقمياً). */
    private fun esc(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                '$' -> sb.append("&#36;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun escMultiline(s: String): String = esc(s.replace("\r\n", "\n").trim()).replace("\n", "<br>")
}
