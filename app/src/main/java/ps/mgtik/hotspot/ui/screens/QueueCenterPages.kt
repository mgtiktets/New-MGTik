@file:OptIn(ExperimentalMaterial3Api::class)

package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.network.QueueSource
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.MgtikCard
import ps.mgtik.hotspot.ui.designsystem.MgtikPanel
import ps.mgtik.hotspot.ui.designsystem.MgtikSearchField
import ps.mgtik.hotspot.ui.designsystem.MgtikSectionHeader
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.mgtikAdaptiveHorizontalPadding
import ps.mgtik.hotspot.ui.theme.Dimens

private fun pageTitle(page: String) = when (page) {
    "simple" -> R.string.qc_simple
    "tree" -> R.string.qc_tree
    "types" -> R.string.qc_types
    "hotspot" -> R.string.qc_hotspot
    "ppp" -> R.string.qc_ppp
    "policies" -> R.string.qc_policies
    "subscribers" -> R.string.qc_subscribers
    "wizard" -> R.string.qc_wizard
    "quality" -> R.string.qc_quality
    "compare" -> R.string.qc_compare
    else -> R.string.qc_packages
}

/** شاشة متخصصة واحدة بشريط علوي ورجوع إلى اللوحة. */
@Composable
internal fun QueuePage(page: String, vm: QueueCenterViewModel, status: @Composable () -> Unit, ask: Ask, onBack: () -> Unit) {
    val list = remember(page) { QueueListState() }
    var search by remember(page) { mutableStateOf("") }
    val d = vm.data
    val path = when (page) {
        "simple" -> "/queue/simple"
        "tree" -> "/queue/tree"
        "types" -> "/queue/type"
        "hotspot" -> "/ip/hotspot/user/profile"
        "ppp" -> "/ppp/profile"
        else -> null
    }
    val rows = d?.let {
        when (page) { "simple" -> it.queues; "tree" -> it.tree; "types" -> it.types; "hotspot" -> it.hotspot; "ppp" -> it.ppp; else -> null }
    }.orEmpty()

    Scaffold(topBar = {
        MgtikTopAppBar(
            title = { Text(stringResource(pageTitle(page))) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { IconButton({ vm.refresh(null) }, enabled = !vm.busy) { Icon(Icons.Default.Refresh, "تحديث") } }
        )
    }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).imePadding(),
            contentPadding = PaddingValues(horizontal = mgtikAdaptiveHorizontalPadding(), vertical = Dimens.SpaceMD),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            item { status() }
            if (page == "quality") item { QualityMonitorSection() }
            else if (d == null) item { Text(if (vm.busy) "جارٍ القراءة من الراوتر…" else "لا توجد بيانات من الراوتر.") }
            else if (path != null) queueList(path, rows, list, vm, ask)
            else when (page) {
                "policies" -> {
                    item {
                        MgtikPanel {
                            MgtikSectionHeader("سياسة موحدة لخدمة", subtitle = "حسابات محلية ويوزر مانجر عبر البروفايل")
                            UnifiedSpeedSection(d, vm.busy) { p, g, ids -> vm.unified(p, g, ids) }
                        }
                    }
                    item { MgtikPanel { SharedCapSection(d.queues, vm.busy) { name, limit, ids -> vm.share(name, limit, ids) } } }
                }
                "wizard" -> {
                    item { MgtikPanel { QueuePlanSection(vm.busy) { items -> vm.plan(items) } } }
                    item { SingleQueueForm(vm, ask) }
                    item { PcqGroupForm(vm, ask) }
                }
                "subscribers" -> {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                            Text("هوتسبوت ${d.subscribers.count { !it.pppoe }}، برودباند ${d.subscribers.count { it.pppoe }}، " +
                                "حد مكرر ${d.subscribers.count { it.policy.name == "DOUBLE" }}")
                            MgtikSearchField(query = search, onQueryChange = { search = it }, placeholder = "بحث")
                        }
                    }
                    items(d.subscribers.filter { it.user.contains(search, true) || it.address.contains(search) }) { s ->
                        MgtikCard(Modifier.fillMaxWidth()) {
                            Text("${s.user} (${s.address})", fontWeight = FontWeight.Bold)
                            Text("${if (s.pppoe) "برودباند" else "الهوتسبوت"}، " +
                                "${if (s.radius) "جلسة معلّمة RADIUS" else "جلسة غير معلّمة RADIUS"}: ${s.policy.title}")
                            if (s.matchedQueues.isNotEmpty()) {
                                Text("الطوابير المطابقة مباشرة: ${s.matchedQueues.joinToString()}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (s.groupQueues.isNotEmpty()) {
                                Text("طوابير مجموعات تشمل العنوان: ${s.groupQueues.joinToString()}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (s.policy == ps.mgtik.hotspot.domain.queue.SpeedSources.Policy.NONE) {
                                Text("لم يُكتشف طابور Simple مطابق؛ قد تظل هناك حدود من البروفايل أو RADIUS أو Queue Tree.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                "compare" -> item { Compare(d, vm) }
                else -> item { Packages(d) }
            }
        }
    }
    if (path != null) QueueListOverlays(path, rows, list, vm, ask)
}

@Composable
private fun SingleQueueForm(vm: QueueCenterViewModel, ask: Ask) {
    val single = remember { mutableStateListOf("", "", "", "") }
    MgtikPanel {
        MgtikSectionHeader("سرعة مستقلة لمشترك")
        listOf("اسم الطابور", "عنوان IP", "الرفع (2M)", "التنزيل (10M)").forEachIndexed { i, label ->
            MgtikTextField(single[i], { single[i] = it.trim() }, label = label, modifier = Modifier.fillMaxWidth())
        }
        Button(enabled = !vm.busy && single.none { it.isBlank() }, onClick = {
            val values = mapOf("name" to single[0], "target" to single[1], "max-limit" to "${single[2]}/${single[3]}")
            ask("إضافة طابور ${single[0]} للهدف ${single[1]} بحد ${single[2]}/${single[3]}. تأكد أن المشترك لا يملك Rate Limit من الراديوس أو طابوراً ديناميكياً.") {
                vm.save("/queue/simple", null, values)
            }
        }) { Text("معاينة") }
    }
}

@Composable
private fun PcqGroupForm(vm: QueueCenterViewModel, ask: Ask) {
    val labels = listOf("اسم المجموعة", "الشبكة (مثل 10.5.50.0/24)", "إجمالي الرفع (20M)", "إجمالي التنزيل (100M)", "رفع المشترك (2M)", "تنزيل المشترك (10M)")
    val form = remember { mutableStateListOf("", "", "", "", "", "") }
    MgtikPanel {
        MgtikSectionHeader("مجموعة PCQ بسقف إجمالي")
        labels.forEachIndexed { i, label ->
            MgtikTextField(form[i], { form[i] = it.trim() }, label = label, modifier = Modifier.fillMaxWidth())
        }
        val rate = Regex("[1-9][0-9]*[kM]")
        val ok = form[0].isNotBlank() && Regex("([0-9]{1,3}[.]){3}[0-9]{1,3}/([1-9]|[12][0-9]|3[0-2])").matches(form[1]) && form.drop(2).all { rate.matches(it) }
        Button(enabled = ok && !vm.busy, onClick = {
            val g = QueueSource.Group(form[0], form[1], form[2], form[3], form[4], form[5])
            ask("سيضاف نوعا PCQ وطابور ${g.name} للهدف ${g.target}، بإجمالي ${g.totalUp}/${g.totalDown} " +
                "ولكل عنوان ${g.userUp}/${g.userDown}. طوابير الهوتسبوت وPPPoE الديناميكية قد تسبقه فلا يشملها السقف.") { vm.apply(g) }
        }) { Text("معاينة") }
    }
}

@Composable
private fun Compare(d: QueueSource.Snapshot, vm: QueueCenterViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Button({ vm.capture() }) { Text("التقاط قياس «قبل»") }
        val b = vm.before
        if (b == null) Text("التقط قياساً، ثم طبّق التغيير وحدّث للمقارنة.")
        else {
            Text("المعالج: ${b.resource["cpu-load"] ?: "؟"}% ← ${d.resource["cpu-load"] ?: "؟"}%")
            d.queues.forEach { q ->
                val old = b.queues.firstOrNull { it[".id"] == q[".id"] }
                MgtikCard(Modifier.fillMaxWidth()) {
                    Text(q["name"].orEmpty(), fontWeight = FontWeight.Bold)
                    Text("السرعة ${old?.get("rate") ?: "جديد"} ← ${q["rate"] ?: "-"}")
                    Text("الإسقاط ${old?.get("dropped") ?: "-"} ← ${q["dropped"] ?: "-"}")
                }
            }
        }
    }
}

/** باقات يوزر مانجر، للقراءة فقط. */
@Composable
private fun Packages(d: QueueSource.Snapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        if (d.limitations.isEmpty()) Text("لا توجد قيود، أو المسار غير مدعوم على هذا الراوتر.")
        d.limitations.forEach { l ->
            val used = d.packages.filter { it["limitation"] == l["name"] }.mapNotNull { it["profile"] }.distinct().joinToString()
            MgtikCard(Modifier.fillMaxWidth()) {
                Text(l["name"].orEmpty(), fontWeight = FontWeight.Bold)
                Text("تنزيل ${l["rate-limit-tx"] ?: "-"}، رفع ${l["rate-limit-rx"] ?: "-"}\nالباقات: ${used.ifBlank { "-" }}")
                val group = l["group-name"].orEmpty()
                if (group.isBlank()) Text("المجموعة غير محددة، فلا يمكن تحديد بروفايل السرعة من هنا.")
                else listOf("الهوتسبوت" to d.hotspot, "البرودباند" to d.ppp).forEach { (service, profiles) ->
                    val p = profiles.firstOrNull { it["name"] == group }
                    Text(if (p == null) "$service: لا يوجد بروفايل باسم $group"
                        else "$service: بروفايل $group، سياسة السرعة: ${p["parent-queue"]?.takeIf { it != "none" } ?: "غير مربوط"}")
                }
            }
        }
    }
}
