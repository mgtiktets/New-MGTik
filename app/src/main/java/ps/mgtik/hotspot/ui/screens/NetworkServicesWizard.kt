package ps.mgtik.hotspot.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ps.mgtik.hotspot.domain.network.NetworkPlans
import ps.mgtik.hotspot.domain.network.NetworkPlans.Request
import ps.mgtik.hotspot.domain.network.NetworkServices
import ps.mgtik.hotspot.domain.network.NetworkServices.Service
import ps.mgtik.hotspot.domain.network.Row as RouterRow
import ps.mgtik.hotspot.ui.theme.Dimens

/** خطوة في المعالج: [ready] يفعّل زر «التالي». */
private class WizardStep(val title: String, val help: String, val ready: Boolean = true, val content: @Composable () -> Unit)

/**
 * معالج خطوة بخطوة لكل خدمة. لا يكتب شيئاً على الراوتر: ينتهي بطلب تُبنى منه معاينة يوافق عليها المشغل.
 * يبقى مفتوحاً تحت المعاينة كي لا تضيع الاختيارات عند الإلغاء.
 */
@Composable
internal fun NetworkWizard(
    service: Service, tables: Map<String, List<RouterRow>>, busy: Boolean, message: String?,
    onPreview: (Request) -> Unit, onClose: () -> Unit
) {
    fun rows(path: String) = tables[path].orEmpty()
    val interfaces = rows("/interface").mapNotNull { it["name"] }
    val suggestion = remember { NetworkPlans.suggestSubnet(tables) }
    val dns = rows(NetworkServices.DNS).firstOrNull().orEmpty()
    val ntp = rows(NetworkServices.NTP_CLIENT).firstOrNull().orEmpty()
    val clock = rows(NetworkServices.CLOCK).firstOrNull().orEmpty()
    val phoneZone = remember { java.util.TimeZone.getDefault().id }
    val hasUpstream = dns["servers"].orEmpty().isNotBlank() || dns["dynamic-servers"].orEmpty().isNotBlank()

    var index by rememberSaveable { mutableStateOf(0) }
    var iface by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var gateway by rememberSaveable { mutableStateOf(suggestion.first) }
    var range by rememberSaveable { mutableStateOf(suggestion.second) }
    var deviceDns by rememberSaveable { mutableStateOf("") }
    var lease by rememberSaveable { mutableStateOf("1h") }
    var existingPool by rememberSaveable { mutableStateOf("") }
    val dynamicDns = dns["dynamic-servers"].orEmpty()
    var wan by rememberSaveable { mutableStateOf("") }
    var withDhcp by rememberSaveable { mutableStateOf(true) }
    var useRadius by rememberSaveable { mutableStateOf(false) }
    var dnsName by rememberSaveable { mutableStateOf("") }
    var html by rememberSaveable { mutableStateOf("hotspot") }
    var profile by rememberSaveable { mutableStateOf("") }
    var rate by rememberSaveable { mutableStateOf("") }
    var radiusAddress by rememberSaveable { mutableStateOf("") }
    // السر لا يُحفظ في حالة النشاط
    var secret by remember { mutableStateOf("") }
    var ppp by rememberSaveable { mutableStateOf(true) }
    var hotspot by rememberSaveable { mutableStateOf(false) }
    var accounting by rememberSaveable { mutableStateOf(true) }
    var servers by rememberSaveable { mutableStateOf(dns["servers"].orEmpty()) }
    var remote by rememberSaveable { mutableStateOf(dns["allow-remote-requests"] == "true") }
    var cache by rememberSaveable { mutableStateOf(dns["cache-size"]?.filter(Char::isDigit) ?: "2048") }
    val ntpCurrent = remember { NetworkServices.ntpServers(ntp).joinToString(",") }
    var preset by rememberSaveable {
        mutableStateOf(if (ntpCurrent.isNotEmpty()) "current" else if (hasUpstream) "pool" else "google-ip")
    }
    var customNtp by rememberSaveable { mutableStateOf("") }
    var zoneChoice by rememberSaveable { mutableStateOf("keep") }
    var customZone by rememberSaveable { mutableStateOf("") }

    val ntpServers = when (preset) {
        "current" -> ntpCurrent
        "pool" -> "0.pool.ntp.org,1.pool.ntp.org"
        "google" -> "time.google.com,time.cloudflare.com"
        "google-ip" -> "216.239.35.0,216.239.35.4"
        else -> customNtp.trim()
    }
    val zone = when (zoneChoice) { "phone" -> phoneZone; "custom" -> customZone.trim(); else -> "" }

    val request: () -> Request = {
        when (service) {
            Service.DHCP -> Request.Dhcp(iface, gateway.trim(), range.trim(),
                deviceDns.trim().ifBlank { gateway.substringBefore('/').trim() }, lease.trim().ifBlank { "1h" }, wan, existingPool)
            Service.HOTSPOT -> Request.Hotspot(name.trim(), iface, gateway.trim(), range.trim(), deviceDns.trim(), dnsName.trim(),
                withDhcp, useRadius, html.trim().ifBlank { "hotspot" }, wan, existingPool)
            Service.PPPOE -> Request.Pppoe(name.trim(), iface, gateway.substringBefore('/').trim(), range.trim(), deviceDns.trim(),
                rate.trim(), useRadius, wan, profile)
            Service.RADIUS -> Request.Radius(radiusAddress.trim(), secret, ppp, hotspot, accounting = accounting)
            Service.DNS -> Request.Dns(servers.trim(), remote, cache.trim())
            Service.NTP -> Request.Ntp(ntpServers, zone)
        }
    }

    val ifaceStep = WizardStep("الواجهة", "المنفذ أو الجسر الذي تتصل به الأجهزة. إن كان المنفذ داخل جسر فاختر الجسر نفسه.", iface.isNotBlank()) {
        NetPick("الواجهة", interfaces, iface) { iface = it }
        if (iface.isNotBlank()) {
            val address = rows(NetworkServices.ADDRESS).filter { it["interface"] == iface }.mapNotNull { it["address"] }
            Text(if (address.isEmpty()) "لا عنوان على $iface؛ سيُضاف العنوان الذي تحدده." else "العنوان الحالي: ${address.joinToString()}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (address.isNotEmpty() && gateway == suggestion.first) SuggestionChip(onClick = { gateway = address.first() },
                label = { Text("استعمل ${address.first()} كبوابة") })
        }
    }
    val addressStep = WizardStep("العناوين", "البوابة هي عنوان الراوتر على هذه الشبكة، والنطاق هو ما يوزَّع على الأجهزة. اقترحنا شبكة غير مستعملة.",
        gateway.isNotBlank() && range.isNotBlank()) {
        NetField("البوابة/القناع", gateway, support = "مثال 192.168.50.1/24") { gateway = it }
        val pools = rows(NetworkServices.POOL).filter { !it["name"].isNullOrEmpty() }
        if (pools.isNotEmpty()) {
            NetChoiceCard("نطاق جديد", "ينشئ المعالج نطاقاً بالعناوين أدناه", existingPool.isBlank()) {
                existingPool = ""; range = suggestion.second
            }
            pools.forEach { p ->
                val n = p.getValue("name")
                NetChoiceCard(n, p["ranges"].orEmpty(), existingPool == n) { existingPool = n; range = p["ranges"].orEmpty() }
            }
        }
        if (existingPool.isBlank()) NetField("نطاق التوزيع", range, support = "أول عنوان - آخر عنوان") { range = it }
        NetField("DNS للأجهزة", deviceDns, support = "فارغ = الراوتر نفسه") { deviceDns = it }
    }
    val internetStep = WizardStep("الإنترنت", "لكي يصل الإنترنت للأجهزة تحتاج قاعدة NAT على منفذ الإنترنت. اختره لنضيفها، أو تخطَّ إن كانت موجودة.") {
        NetChoiceCard("بدون تعديل", "لا تُضاف قاعدة في الجدار الناري", wan.isBlank()) { wan = "" }
        interfaces.filter { it != iface }.forEach { i ->
            NetChoiceCard(i, "إضافة masquerade للشبكة الجديدة عبر $i", wan == i) { wan = i }
        }
    }

    val steps: List<WizardStep> = when (service) {
        Service.DHCP -> listOf(ifaceStep, addressStep,
            WizardStep("مدة العقد", "كم يحتفظ الجهاز بعنوانه قبل التجديد. قصيرة للشبكات العامة، طويلة للمكاتب.", lease.isNotBlank()) {
                listOf("10m" to "شبكة عامة مزدحمة", "1h" to "مناسبة غالباً", "1d" to "منزل أو مكتب").forEach { (v, hint) ->
                    NetChoiceCard(v, hint, lease == v) { lease = v }
                }
                NetField("مدة مخصصة", lease) { lease = it }
            }, internetStep)
        Service.HOTSPOT -> listOf(
            WizardStep("الخدمة", ifaceStep.help, name.isNotBlank() && iface.isNotBlank()) {
                NetField("اسم الخدمة", name, support = "مثل cafe أو hs-hall") { name = it }
                ifaceStep.content()
            },
            WizardStep("العناوين", addressStep.help, addressStep.ready) {
                addressStep.content()
                NetSwitchRow("إنشاء خادم DHCP", "ألغِه فقط إن كان على الواجهة DHCP يعمل", withDhcp) { withDhcp = it }
            },
            WizardStep("صفحة الدخول والمصادقة", "مكان التحقق من اسم المستخدم وكلمة المرور.") {
                NetChoiceCard("مستخدمو الراوتر", "الحسابات المحلية في Hotspot", !useRadius) { useRadius = false }
                NetChoiceCard("خادم RADIUS", "User Manager أو خادم خارجي؛ يجب إعداد RADIUS أولاً", useRadius) { useRadius = true }
                NetField("اسم صفحة الدخول (اختياري)", dnsName, support = "مثل login.lan") { dnsName = it }
                val dirs = (rows(NetworkServices.HOTSPOT_PROFILE).mapNotNull { it["html-directory"]?.ifBlank { null } } + "hotspot").distinct()
                NetPick("مجلد صفحات الدخول", dirs, html) { html = it }
            },
            internetStep)
        Service.PPPOE -> listOf(
            WizardStep("الخدمة", ifaceStep.help, name.isNotBlank() && iface.isNotBlank()) {
                NetField("اسم الخدمة", name, support = "يظهر للمشترك كـ Service Name") { name = it }
                ifaceStep.content()
            },
            WizardStep("باقة المشتركين", "البروفايل يحدد العناوين والسرعة. البروفايلات تُدار في مركز البرودباند، ويمكنك استعمال أحدها هنا.",
                profile.isNotBlank() || (gateway.isNotBlank() && range.isNotBlank())) {
                NetChoiceCard("بروفايل جديد", "ينشئ نطاق عناوين وبروفايلاً لهذه الخدمة", profile.isBlank()) { profile = "" }
                rows(NetworkServices.PPP_PROFILE).filter { !it["name"].isNullOrEmpty() }.forEach { p ->
                    val n = p.getValue("name")
                    NetChoiceCard(n, listOfNotNull(p["remote-address"]?.let { "العناوين: $it" }, p["rate-limit"]?.let { "السرعة: $it" })
                        .joinToString(" · ").ifEmpty { "بلا نطاق أو سرعة" }, profile == n) { profile = n }
                }
                if (profile.isBlank()) {
                    NetField("العنوان المحلي للراوتر", gateway.substringBefore('/')) { gateway = it }
                    NetField("نطاق المشتركين", range) { range = it }
                    NetField("DNS (اختياري)", deviceDns) { deviceDns = it }
                    NetField("السرعة (اختياري)", rate, support = "رفع/تنزيل مثل 5M/10M") { rate = it }
                }
            },
            WizardStep("المصادقة", "أين توجد حسابات المشتركين.") {
                NetChoiceCard("حسابات PPP على الراوتر", "تُدار من مركز البرودباند", !useRadius) { useRadius = false }
                NetChoiceCard("خادم RADIUS", "يفعّل use-radius لكل اتصالات PPP", useRadius) { useRadius = true }
            },
            internetStep)
        Service.RADIUS -> listOf(
            WizardStep("الخادم", "الراوتر هنا عميل فقط: أدخل عنوان خادم RADIUS الموجود والمفتاح المتفق عليه معه.",
                radiusAddress.isNotBlank() && secret.isNotBlank()) {
                NetField("عنوان خادم RADIUS", radiusAddress) { radiusAddress = it }
                NetField("المفتاح السري", secret, secret = true) { secret = it }
            },
            WizardStep("الخدمات", "الخدمات التي تسأل هذا الخادم عن المستخدمين.", ppp || hotspot) {
                NetSwitchRow("PPP / PPPoE", "يشمل اتصالات VPN على الراوتر", ppp) { ppp = it }
                NetSwitchRow("Hotspot", "يطبَّق على ملفات Hotspot المستعملة", hotspot) { hotspot = it }
                NetSwitchRow("المحاسبة Accounting", "إرسال استهلاك الجلسات للخادم", accounting) { accounting = it }
            })
        Service.DNS -> listOf(
            WizardStep("خوادم DNS", "الخوادم التي يسألها الراوتر عن أسماء المواقع.", servers.isNotBlank() || dynamicDns.isNotBlank()) {
                if (dynamicDns.isNotBlank()) NetChoiceCard("خوادم المزود فقط", dynamicDns, servers.isBlank()) { servers = "" }
                listOf("1.1.1.1,8.8.8.8" to "Cloudflare + Google", "8.8.8.8,8.8.4.4" to "Google",
                    "9.9.9.9,149.112.112.112" to "Quad9 (يحجب المواقع الخبيثة)").forEach { (v, label) ->
                    NetChoiceCard(label, v, servers == v) { servers = v }
                }
                NetField("خوادم مخصصة", servers, support = "عناوين IP مفصولة بفواصل") { servers = it }
            },
            WizardStep("السلوك", "الراوتر محلل DNS مع ذاكرة مؤقتة وسجلات ثابتة، وليس خادماً سلطوياً.", cache.isNotBlank()) {
                NetSwitchRow("الإجابة على أجهزة الشبكة", "Allow Remote Requests؛ لازم إن كانت الأجهزة تستعمل الراوتر كـ DNS", remote) { remote = it }
                NetField("حجم الذاكرة المؤقتة KiB", cache, support = "2048 مناسب للأجهزة الصغيرة") { cache = it }
            })
        Service.NTP -> listOf(
            WizardStep("الوضع الحالي", "مزامنة الوقت تضبط ساعة الراوتر من الإنترنت. بدونها تضيع الساعة بعد انقطاع الكهرباء فتختل السجلات وانتهاء الاشتراكات.") {
                NetInfoCard(listOf(
                    "وقت الراوتر" to "${clock["date"].orEmpty()} ${clock["time"].orEmpty()}".trim().ifEmpty { "غير مقروء" },
                    "المنطقة الزمنية" to clock["time-zone-name"].orEmpty().ifBlank { "غير مقروءة" },
                    "NTP Client" to if (ntp["enabled"] == "true") "مفعّل" else "متوقف",
                    "الخوادم" to ntpCurrent.ifEmpty { "لا شيء" },
                    "المزامنة" to if (ntp["enabled"] != "true") "—" else if (NetworkServices.ntpSynced(ntp)) "تمت" else "لم تتم"
                ))
            },
            WizardStep("خادم الوقت", if (hasUpstream) "اختر مصدر الوقت." else "لا يوجد DNS على الراوتر: استعمل العناوين الرقمية أو أعدّ DNS أولاً.",
                ntpServers.isNotBlank()) {
                if (ntpCurrent.isNotEmpty()) NetChoiceCard("الخوادم الحالية", ntpCurrent, preset == "current") { preset = "current" }
                NetChoiceCard("مجموعة pool.ntp.org", "خوادم عامة موزعة · الخيار المعتاد", preset == "pool") { preset = "pool" }
                NetChoiceCard("Google + Cloudflare", "time.google.com و time.cloudflare.com", preset == "google") { preset = "google" }
                NetChoiceCard("عناوين IP (بلا DNS)", "216.239.35.0 و 216.239.35.4", preset == "google-ip") { preset = "google-ip" }
                NetChoiceCard("خادم مخصص", "خادم داخلي أو من مزود الخدمة", preset == "custom") { preset = "custom" }
                if (preset == "custom") NetField("العناوين أو الأسماء", customNtp, support = "بفواصل") { customNtp = it }
            },
            WizardStep("المنطقة الزمنية", "NTP يضبط الوقت العالمي؛ المنطقة الزمنية تحوله إلى وقتك المحلي.", zoneChoice != "custom" || customZone.isNotBlank()) {
                NetChoiceCard("إبقاء الحالية", clock["time-zone-name"].orEmpty().ifBlank { "غير معروفة" }, zoneChoice == "keep") { zoneChoice = "keep" }
                NetChoiceCard("منطقة هذا الهاتف", phoneZone, zoneChoice == "phone") { zoneChoice = "phone" }
                NetChoiceCard("مخصصة", "مثل Asia/Gaza أو Asia/Hebron", zoneChoice == "custom") { zoneChoice = "custom" }
                if (zoneChoice == "custom") NetField("المنطقة", customZone) { customZone = it }
            })
    }

    val review = WizardStep("المراجعة", "راجع المسار ثم افحص. لن يُنفَّذ شيء قبل موافقتك على المعاينة.") {
        val summary = when (service) {
            Service.DHCP -> "أجهزة ← $iface ← DHCP $range ← البوابة $gateway" + wan.takeIf { it.isNotBlank() }?.let { " ← NAT عبر $it" }.orEmpty()
            Service.HOTSPOT -> "أجهزة ← $iface ← Hotspot $name ← ${if (useRadius) "RADIUS" else "مستخدمو الراوتر"} ← ${wan.ifBlank { "الإنترنت" }}"
            Service.PPPOE -> "مشترك ← $iface ← PPPoE $name ← ${profile.ifBlank { "بروفايل جديد" }} ← ${wan.ifBlank { "الإنترنت" }}"
            Service.RADIUS -> "${listOfNotNull("PPP".takeIf { ppp }, "Hotspot".takeIf { hotspot }).joinToString(" و")} ← الراوتر ← $radiusAddress"
            Service.DNS -> "أجهزة ← الراوتر ← ${servers.ifBlank { "خوادم المزود" }}"
            Service.NTP -> "$ntpServers ← الراوتر" + zone.takeIf { it.isNotBlank() }?.let { " ← $it" }.orEmpty()
        }
        NetFlowDiagram(summary)
    }
    val all = steps + review
    val current = index.coerceIn(0, all.lastIndex)
    val step = all[current]

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { if (current == 0) onClose() else index = current - 1 }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(Dimens.SpaceLG),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("معالج ${serviceTitle(service)}", style = MaterialTheme.typography.titleLarge)
                        Text("الخطوة ${current + 1} من ${all.size}", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, "إغلاق") }
                }
                LinearProgressIndicator(progress = { (current + 1f) / all.size }, modifier = Modifier.fillMaxWidth())
                if (busy) Text("جارٍ التنفيذ…", style = MaterialTheme.typography.bodyMedium)
                else message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                key(current) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Text(step.title, style = MaterialTheme.typography.titleMedium)
                        Text(step.help, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        step.content()
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                    OutlinedButton(onClick = { if (current == 0) onClose() else index = current - 1 }, modifier = Modifier.weight(1f)) {
                        Text(if (current == 0) "إلغاء" else "السابق")
                    }
                    if (current < all.lastIndex) Button(onClick = { index = current + 1 }, enabled = step.ready, modifier = Modifier.weight(1f)) {
                        Text("التالي")
                    } else Button(onClick = { onPreview(request()) }, enabled = !busy && steps.all { it.ready }, modifier = Modifier.weight(1f)) {
                        Text("فحص ومعاينة")
                    }
                }
            }
        }
    }
}

@Composable
internal fun NetField(label: String, value: String, secret: Boolean = false, support: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        supportingText = support?.let { { Text(it) } },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable
internal fun NetCheck(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(value, onChange); Text(label) }
}

@Composable
internal fun NetSwitchRow(title: String, help: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange)
    }
}

@Composable
internal fun NetPick(label: String, options: List<String>, value: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text("$label: ${value.ifBlank { "اختر" }}") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { onPick(o); open = false }) }
        }
    }
}

@Composable
internal fun NetChoiceCard(title: String, help: String, selected: Boolean, onClick: () -> Unit) {
    OutlinedCard(
        onClick = onClick, modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(Dimens.SpaceXXS, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(Modifier.padding(Dimens.SpaceMD), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            RadioButton(selected, onClick = null)
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun NetInfoCard(lines: List<Pair<String, String>>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            lines.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth()) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, Modifier.weight(1.4f), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** رسم رأسي للمسار: كل «←» سهم إلى المربع التالي. */
@Composable
internal fun NetFlowDiagram(flow: String) {
    val nodes = flow.split("←").map { it.trim() }.filter { it.isNotEmpty() }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        nodes.forEachIndexed { i, node ->
            if (i > 0) Icon(Icons.Default.ArrowDownward, null, tint = MaterialTheme.colorScheme.primary)
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(0.85f)) {
                Box(Modifier.padding(Dimens.SpaceMD), contentAlignment = Alignment.Center) {
                    Text(node, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        }
    }
}
