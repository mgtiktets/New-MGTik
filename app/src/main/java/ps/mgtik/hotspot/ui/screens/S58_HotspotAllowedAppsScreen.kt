package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApp
import ps.mgtik.hotspot.domain.hotspot.HotspotAllowedApps
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.HotspotAllowedAppsViewModel
import java.util.UUID

@Composable
fun S58_HotspotAllowedAppsScreen(
    onBack: () -> Unit,
    viewModel: HotspotAllowedAppsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var profileMenu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<HotspotAllowedApp?>(null) }
    var confirmApply by remember { mutableStateOf(false) }
    var confirmRollback by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text("بروفايلات التطبيقات المسموحة") },
                navigationIcon = {
                    MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", onClick = onBack)
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.loading || state.busy) item { MgtikLinearProgress(Modifier.fillMaxWidth()) }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("اختر بروفايل Hotspot", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BoxProfileMenu(
                                selected = state.selectedProfile,
                                expanded = profileMenu,
                                onExpanded = { profileMenu = it },
                                profiles = state.profiles.map { it.name },
                                onSelect = viewModel::selectProfile,
                                modifier = Modifier.weight(1f)
                            )
                            MgtikIconButton(icon = Icons.Default.Refresh, contentDescription = "تحديث", onClick = viewModel::refresh, enabled = !state.busy)
                        }
                        Text(
                            "تُربط أجهزة مستخدمي هذا البروفايل بقائمة مصدر عند تسجيل الدخول. يُحجب الإنترنت عنهم إلا الوجهات المختارة، مع إبقاء الشبكات المحلية متاحة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (state.activeOnRouter) {
                            Text(
                                if (state.rollbackAvailable) "السياسة مطبّقة على الراوتر — التراجع متاح. للتعديل: تراجع أولاً، ثم غيّر التطبيقات وأعد المعاينة."
                                else "السياسة موجودة على الراوتر، لكن لقطة الاستعادة المحلية غير متاحة؛ التراجع الآلي معطّل حفاظاً على الإعداد الأصلي.",
                                color = if (state.rollbackAvailable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
            if (state.profiles.isEmpty() && !state.loading) {
                item { Text("لم يتم العثور على بروفايلات Hotspot على الراوتر.") }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("التطبيقات", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("فعّل التطبيق لتضمين دوميناته في سياسة السماح.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(onClick = {
                        editing = HotspotAllowedApp("custom-" + UUID.randomUUID().toString().take(8), "", false, emptyList())
                    }, enabled = !state.busy && !state.activeOnRouter) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Text("إضافة")
                    }
                }
            }
            items(state.apps, key = { it.id }) { app ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(app.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("${app.domains.size} دومين", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(
                                checked = app.enabled,
                                onCheckedChange = { viewModel.setEnabled(app.id, it) },
                                enabled = !state.busy && !state.activeOnRouter
                            )
                        }
                        Text(
                            app.domains.joinToString("، ").ifBlank { "لا توجد دومينات" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { editing = app }, enabled = !state.busy && !state.activeOnRouter) { Text("تعديل الدومينات") }
                            if (app.id.startsWith("custom-")) {
                                TextButton(onClick = { viewModel.deleteCustomApp(app.id) }, enabled = !state.busy && !state.activeOnRouter) { Text("حذف") }
                            }
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("المراجعة والتنفيذ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "تبديل التطبيقات وتعديل الدومينات يحفظ محلياً فقط. زر المعاينة يقرأ الراوتر ويعرض الأوامر دون تنفيذها.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = viewModel::preview,
                            enabled = state.selectedProfile != null && !state.busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("معاينة أوامر RouterOS") }
                        if (state.activeOnRouter && state.rollbackAvailable) {
                            OutlinedButton(
                                onClick = { confirmRollback = true },
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("التراجع عن تطبيق هذا البروفايل") }
                        }
                    }
                }
            }
            state.error?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
            state.message?.let { message ->
                item { Text(message, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            }
            state.preview?.let { plan ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("معاينة فعلية — RouterOS ${plan.routerVersion}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("البروفايل: ${plan.profileName}")
                            Text("قائمة المستخدمين: ${plan.sourceList}")
                            plan.blockingReason?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                            }
                            plan.warnings.forEach { Text("تنبيه: $it", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall) }
                            if (plan.commands.isEmpty() && plan.isValid) {
                                Text("لا توجد تغييرات؛ الإعدادات المملوكة للميزة متزامنة بالفعل.")
                            }
                            Text("الأوامر التي ستُرسل بعد موافقتك", fontWeight = FontWeight.SemiBold)
                            if (plan.commands.isEmpty()) {
                                Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                Column(
                                    Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    plan.commands.forEach { command ->
                                        Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            if (plan.isValid && plan.hasChanges) {
                                Button(onClick = { confirmApply = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                                    Text("موافقة وتطبيق على الراوتر")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { app ->
        AllowedAppEditor(
            initial = app,
            onDismiss = { editing = null },
            onSave = { saved -> viewModel.saveApp(saved); editing = null }
        )
    }
    if (confirmApply) {
        MgtikAlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text("تأكيد تطبيق السياسة") },
            text = { Text("سيتم إضافة قواعد السماح ثم قاعدة منع لبقية الإنترنت لهذا البروفايل فقط، قبل قواعد FastTrack وAccept. لن تُلمس العناصر التي لا تحمل تعليق MGTIK الخاص بالميزة. هل توافق؟") },
            confirmButton = {
                TextButton(onClick = { confirmApply = false; viewModel.applyPreview() }) { Text("نعم، طبّق") }
            },
            dismissButton = { TextButton(onClick = { confirmApply = false }) { Text("إلغاء") } }
        )
    }
    if (confirmRollback) {
        MgtikAlertDialog(
            onDismissRequest = { confirmRollback = false },
            title = { Text("تأكيد التراجع") },
            text = { Text("ستُزال قواعد وعناصر هذه الميزة فقط، وتُعاد قيمة address-list الأصلية للبروفايل. لن تُحذف أي قاعدة أخرى.") },
            confirmButton = {
                TextButton(onClick = { confirmRollback = false; viewModel.rollback() }) { Text("تراجع") }
            },
            dismissButton = { TextButton(onClick = { confirmRollback = false }) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun BoxProfileMenu(
    selected: String?,
    expanded: Boolean,
    onExpanded: (Boolean) -> Unit,
    profiles: List<String>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    androidx.compose.foundation.layout.Box(modifier) {
        OutlinedButton(onClick = { onExpanded(true) }, enabled = profiles.isNotEmpty()) {
            Text(selected ?: "اختر بروفايل")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { onExpanded(false) }) {
            profiles.forEach { profile ->
                DropdownMenuItem(
                    text = { Text(profile) },
                    onClick = { onSelect(profile); onExpanded(false) }
                )
            }
        }
    }
}

@Composable
private fun AllowedAppEditor(
    initial: HotspotAllowedApp,
    onDismiss: () -> Unit,
    onSave: (HotspotAllowedApp) -> Unit
) {
    var name by rememberSaveable(initial.id) { mutableStateOf(initial.name) }
    var domainsText by rememberSaveable(initial.id) { mutableStateOf(initial.domains.joinToString("\n")) }
    val normalized = domainsText.lineSequence().mapNotNull(HotspotAllowedApps::domain).distinct().toList()
    val invalid = domainsText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
        .filter { HotspotAllowedApps.domain(it) == null }.toList()
    val candidate = initial.copy(name = name.trim(), domains = normalized)
    val valid = HotspotAllowedApps.isValid(candidate) && invalid.isEmpty()

    MgtikAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.name.isBlank()) "إضافة تطبيق" else "تعديل ${initial.name}") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ps.mgtik.hotspot.ui.designsystem.MgtikTextField(value = name, onValueChange = { name = it }, label = "اسم التطبيق")
                OutlinedTextField(
                    domainsText, { domainsText = it },
                    label = { Text("الدومينات — دومين واحد في كل سطر") },
                    supportingText = { Text("أدخل أسماء كاملة مثل api.example.com دون * أو https://") },
                    minLines = 4, modifier = Modifier.fillMaxWidth()
                )
                if (invalid.isNotEmpty()) {
                    Text("دومينات غير صالحة: ${invalid.joinToString("، ")}", color = MaterialTheme.colorScheme.error)
                }
                if (normalized.any { it in setOf("google.com", "googleapis.com", "gstatic.com", "facebook.com", "fbcdn.net", "cloudflare.com", "amazonaws.com") }) {
                    Text("تنبيه: بعض هذه النطاقات مشتركة وقد تسمح بخدمات أخرى على عناوين IP نفسها.", color = MaterialTheme.colorScheme.tertiary)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(candidate) }, enabled = valid) { Text("حفظ محلي") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}
