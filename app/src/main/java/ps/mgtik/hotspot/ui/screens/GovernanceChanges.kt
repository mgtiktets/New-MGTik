package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.domain.governance.change.ChangeKind
import ps.mgtik.hotspot.domain.governance.change.ChangeRequest
import ps.mgtik.hotspot.domain.governance.change.ImpactAnalyzer
import ps.mgtik.hotspot.domain.governance.change.RequestStatus
import ps.mgtik.hotspot.domain.governance.config.SectionId
import ps.mgtik.hotspot.ui.viewmodel.ChangeStep
import ps.mgtik.hotspot.ui.viewmodel.GovernanceChangesViewModel
import java.text.DateFormat
import java.util.Date

private fun sectionTitle(id: SectionId) = when (id) {
    SectionId.INTERFACES -> "واجهة"
    SectionId.IP_ADDRESS -> "عنوان IP"
    SectionId.FIREWALL_FILTER -> "Firewall"
    SectionId.NAT -> "NAT"
    SectionId.SERVICES -> "خدمة"
    SectionId.DNS -> "DNS"
    else -> id.path
}

@Composable
internal fun GovernanceChanges(viewModel: GovernanceChangesViewModel) {
    val state by viewModel.ui.collectAsState()
    LaunchedEffect(Unit) { viewModel.refresh() }
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp)) }
    when (state.step) {
        ChangeStep.LIST -> {
            Button(onClick = { viewModel.newRequest() }, enabled = !state.busy) { Text("طلب جديد") }
            Text("الطلبات للتحليل والتوثيق فقط، ولا تُنفَّذ على الراوتر.", style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.requests, key = { it.id }) { r ->
                    Card(onClick = { viewModel.open(r) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("${r.kind.label}: ${r.label}", style = MaterialTheme.typography.titleSmall)
                            Text("خطر ${r.impact.risk.label} · ${r.status.label}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        ChangeStep.FORM -> {
            val section = state.section
            var kind by remember(section) { mutableStateOf(ImpactAnalyzer.kinds(section).first()) }
            var value by remember { mutableStateOf("") }
            var reason by remember { mutableStateOf("") }
            val choices = state.snapshot?.sections?.get(section)?.items.orEmpty()
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ImpactAnalyzer.SUPPORTED) { id ->
                    FilterChip(selected = id == section, onClick = { viewModel.selectSection(id) }, label = { Text(sectionTitle(id)) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImpactAnalyzer.kinds(section).forEach { k ->
                    FilterChip(selected = k == kind, onClick = { kind = k }, label = { Text(k.label) })
                }
            }
            if (kind == ChangeKind.SET_DNS) OutlinedTextField(value, { value = it }, label = { Text("الخوادم الجديدة") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(reason, { reason = it }, label = { Text("سبب التغيير") }, modifier = Modifier.fillMaxWidth())
            Text("اختر العنصر لتحليله:", modifier = Modifier.padding(vertical = 8.dp))
            if (choices.isEmpty()) Text("لا عناصر في هذا القسم ضمن أحدث لقطة.")
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(choices) { item ->
                    Card(onClick = { viewModel.analyze(item, kind, value, reason) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(GovernanceChangesViewModel.label(section, item))
                            if (item.fields["disabled"] == "true") Text("معطّل", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        ChangeStep.DETAIL -> state.current?.let { RequestDetail(it, state.saved, state.busy, viewModel) }
    }
}

@Composable
private fun RequestDetail(r: ChangeRequest, saved: Boolean, busy: Boolean, viewModel: GovernanceChangesViewModel) {
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${r.kind.label}: ${r.label}", style = MaterialTheme.typography.titleMedium)
                Text("قبل: ${r.before.ifBlank { "-" }}")
                Text("بعد: ${r.after}")
                if (r.reason.isNotBlank()) Text("السبب: ${r.reason}")
                Text("مستوى الخطر: ${r.impact.risk.label}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                r.impact.reasons.forEach { Text("• $it") }
                Text("بني على لقطة ${format.format(Date(r.basedOnMs))}", style = MaterialTheme.typography.bodySmall)
                Text("إعدادات مرتبطة: ${r.impact.affected.size}", style = MaterialTheme.typography.titleSmall)
            }
        }
        items(r.impact.affected) { d ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("${d.section.path}  ${d.key}")
                    Text("${d.why} · علاقة ${d.link.label}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Column {
                Text("لا يشمل التحليل: ${r.impact.unknowns.joinToString("، ")}", style = MaterialTheme.typography.bodySmall)
                if (!saved) Button(onClick = { viewModel.save() }, enabled = !busy) { Text("حفظ كمسودة") }
                else if (r.status == RequestStatus.DRAFT) OutlinedButton(onClick = { viewModel.cancelRequest() }, enabled = !busy) { Text("إلغاء الطلب") }
            }
        }
    }
}
