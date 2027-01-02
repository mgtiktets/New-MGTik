package ps.mgtik.hotspot.ui.screens.discovery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.components.chips.MgtikStatusChip
import ps.mgtik.hotspot.ui.components.chips.StatusTone
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.theme.Dimens

private enum class ProfileEdit { NONE, NAME, TYPE, NOTE }

/**
 * Device Intelligence Profile: الهوية بثقة مستقلة لكل حقل، شرح القرار، الأدلة بمصادرها، سجل المحاولات، المعلومات التشغيلية.
 * الإجراءات: اثنان رئيسيان ظاهران، والبقية في قائمة واحدة، والتحرير مضمّن داخل الصفحة (بلا نوافذ منبثقة).
 * الاسم والنوع والملاحظة تُمرَّر للحفظ المحلي عبر onSaveLocal؛ قرار الاقتراح حالة عرض مؤقتة ولا يُعد اعتماداً دائماً.
 */
@Composable
fun DeviceProfileScreen(
    device: DeviceUi, offline: Boolean,
    onRetryIdentify: () -> Unit = {}, onOpenAdmin: () -> Unit = {},
    onSaveLocal: (name: String, kind: Kind, note: String, onComplete: (Boolean, String?) -> Unit) -> Unit = { _, _, _, done -> done(false, "تعذر حفظ بيانات الجهاز.") },
    excluded: Boolean = false, onToggleExclude: () -> Unit = {}, onOpenDiagnostics: () -> Unit = {},
    onConfirmSuggestion: (Suggestion, name: String, note: String, onComplete: (Boolean, String?) -> Unit) -> Unit = { _, _, _, done -> done(false, "تعذر اعتماد الجهاز.") },
    onRegisterAndMonitor: (name: String, kind: Kind, note: String, onComplete: (Boolean, String?) -> Unit) -> Unit = { _, _, _, done -> done(false, "تعذر تسجيل الجهاز.") },
    modifier: Modifier = Modifier
) {
    var edit by rememberSaveable(device.id) { mutableStateOf(ProfileEdit.NONE) }
    var localName by rememberSaveable(device.id) { mutableStateOf(device.name.orEmpty()) }
    var localKind by rememberSaveable(device.id) { mutableStateOf(device.kind) }
    var note by rememberSaveable(device.id) { mutableStateOf(device.note.orEmpty()) }
    var localSaving by rememberSaveable(device.id) { mutableStateOf(false) }
    var localSaveMessage by rememberSaveable(device.id) { mutableStateOf<String?>(null) }
    var localSaveFailed by rememberSaveable(device.id) { mutableStateOf(false) }
    var suggestionDecision by rememberSaveable(device.id) { mutableStateOf<Boolean?>(null) }
    var suggestionSaving by rememberSaveable(device.id) { mutableStateOf(false) }
    var suggestionMessage by rememberSaveable(device.id) { mutableStateOf<String?>(null) }
    var registerRunning by rememberSaveable(device.id) { mutableStateOf(false) }
    var registerMessage by rememberSaveable(device.id) { mutableStateOf<String?>(null) }
    var registerFailed by rememberSaveable(device.id) { mutableStateOf(false) }
    var menu by rememberSaveable(device.id) { mutableStateOf(false) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SectionSpacing)) {
        // رأس: اسم + محوران منفصلان (اتصال / تعرّف)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
            Icon(localKind.icon(), null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Text(localName.ifBlank { device.displayName }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                    ConnLabel(device.conn)
                    IdentChip(device.ident)
                }
            }
        }

        // إجراءات: رئيسيان + المزيد
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
            MgtikButton(text = stringResource(R.string.nd_act_retry), icon = Icons.Default.Refresh, onClick = onRetryIdentify, enabled = !offline, modifier = Modifier.weight(1f))
            MgtikButton(text = stringResource(R.string.nd_act_open_admin), icon = Icons.Default.OpenInBrowser, onClick = onOpenAdmin, enabled = device.manageable && device.ip != null && !offline, modifier = Modifier.weight(1f), style = MgtikButtonStyle.Secondary)
            Column {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.nd_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("تسجيل الجهاز وبدء مراقبته") }, enabled = !registerRunning, onClick = {
                        menu = false
                        registerRunning = true
                        registerMessage = null
                        onRegisterAndMonitor(localName, localKind, note) { success, message ->
                            registerRunning = false
                            registerFailed = !success
                            registerMessage = message
                        }
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.nd_act_rename)) }, onClick = { edit = ProfileEdit.NAME; menu = false })
                    DropdownMenuItem(text = { Text(stringResource(R.string.nd_act_set_type)) }, onClick = { edit = ProfileEdit.TYPE; menu = false })
                    DropdownMenuItem(text = { Text(stringResource(R.string.nd_act_note)) }, onClick = { edit = ProfileEdit.NOTE; menu = false })
                    DropdownMenuItem(text = { Text(stringResource(R.string.nd_act_refresh_info)) }, enabled = !offline, onClick = { onRetryIdentify(); menu = false })
                    DropdownMenuItem(text = { Text((if (excluded) "✓ " else "") + stringResource(R.string.nd_exclude_toggle)) }, onClick = { onToggleExclude(); menu = false })
                    DropdownMenuItem(text = { Text(stringResource(R.string.nd_diag_open)) }, onClick = { onOpenDiagnostics(); menu = false })
                }
            }
        }
        if (!device.manageable || device.ip == null) Text(stringResource(R.string.nd_admin_unavailable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (registerRunning || registerMessage != null) Text(if (registerRunning) "جارٍ تسجيل الجهاز وتفعيل المراقبة…" else registerMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = if (registerFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)

        // تحرير مضمّن
        AnimatedVisibility(edit != ProfileEdit.NONE) {
            SectionCard(stringResource(R.string.nd_edit_title), trailing = {
                MgtikButton(text = if (localSaving) "جارٍ الحفظ…" else stringResource(R.string.nd_done), style = MgtikButtonStyle.Text, onClick = {
                    localSaving = true
                    localSaveMessage = null
                    onSaveLocal(localName, localKind, note) { success, message ->
                        localSaving = false
                        localSaveMessage = message
                        localSaveFailed = !success
                        if (success) edit = ProfileEdit.NONE
                    }
                }, enabled = !localSaving)
            }) {
                when (edit) {
                    ProfileEdit.NAME -> MgtikTextField(localName, { localName = it }, stringResource(R.string.nd_edit_name_label), hint = stringResource(R.string.nd_edit_local_only))
                    ProfileEdit.TYPE -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Kind.entries.forEach { k -> MgtikFilterChip(selected = localKind == k, onClick = { localKind = k }, label = stringResource(k.label)) }
                    }
                    ProfileEdit.NOTE -> MgtikTextField(note, { note = it }, stringResource(R.string.nd_act_note), singleLine = false, minLines = 2)
                    ProfileEdit.NONE -> Unit
                }
                localSaveMessage?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = if (localSaveFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                }
            }
        }

        // هوية مقترحة بانتظار قرار المستخدم
        val s = device.suggestion
        if (s != null && suggestionDecision == null) {
            SectionCard(stringResource(R.string.nd_suggest_title)) {
                Text(listOfNotNull(stringResource(s.kind.label), s.vendor, s.model).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.nd_suggest_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    MgtikButton(text = if (suggestionSaving) "جارٍ الحفظ…" else stringResource(R.string.nd_confirm), onClick = {
                        suggestionSaving = true
                        suggestionMessage = null
                        onConfirmSuggestion(s, localName, note) { success, message ->
                            suggestionSaving = false
                            suggestionMessage = message
                            if (success) {
                                suggestionDecision = true
                                localKind = s.kind
                            }
                        }
                    }, enabled = !suggestionSaving)
                    MgtikButton(text = stringResource(R.string.nd_reject), onClick = { suggestionDecision = false }, enabled = !suggestionSaving, style = MgtikButtonStyle.Text)
                    suggestionMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (suggestionDecision == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
                }
            }
        } else if (suggestionDecision != null) {
            Text(stringResource(if (suggestionDecision == true) R.string.nd_suggest_confirmed else R.string.nd_suggest_rejected), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // الهوية: لكل حقل ثقته الخاصة
        SectionCard(stringResource(R.string.nd_identity_title)) {
            KeyValue(stringResource(R.string.nd_field_vendor), device.vendorActual ?: device.vendorRegistered) { ConfidenceMeter(device.vendorConf, showLabel = false) }
            Text(stringResource(R.string.nd_conf_vendor_score, (device.vendorConfidenceScore * 100).toInt()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            KeyValue(stringResource(R.string.nd_field_model), device.model) { ConfidenceMeter(device.modelConf, showLabel = false) }
            Text(stringResource(R.string.nd_conf_model_score, (device.modelConfidenceScore * 100).toInt()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            KeyValue(stringResource(R.string.nd_field_kind), stringResource(localKind.label)) { ConfidenceMeter(device.kindConf, showLabel = false) }
            Text(stringResource(R.string.nd_conf_kind_score, (device.kindConfidenceScore * 100).toInt()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            KeyValue(stringResource(R.string.nd_field_hostname), device.hostname)
            KeyValue("IP", device.ip, mono = true)
            KeyValue("MAC", device.mac, mono = true) { MgtikStatusChip(stringResource(device.macKind.label), if (device.macKind == MacKind.LOCAL_RANDOM) StatusTone.WARNING else StatusTone.NEUTRAL) }
            KeyValue(stringResource(R.string.nd_iface), device.iface, mono = true)
        }

        // أدلة الاتصال الشبكي منفصلة عن هوية الجهاز: لا تُعرض واجهة Bridge كوصلة فيزيائية مؤكدة.
        SectionCard("معلومات الاتصال الشبكي") {
            KeyValue("واجهة الراوتر المرصودة", device.iface, mono = true)
            KeyValue("منفذ Bridge Host", device.attachmentPort, mono = true)
            KeyValue("واجهة الجهاز المعلنة", device.remoteInterface, mono = true)
            KeyValue("مصدر علاقة الجار", device.linkDetail)
            if (device.parentId != null && device.linkSource != null) {
                Text("أعلن الجهاز عن نفسه عبر Neighbor Discovery؛ هذا دليل جوار بروتوكولي وليس إثباتاً لمسار كابل مباشر.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (device.attachmentPort != null) {
                Text("ظهر عنوان MAC على منفذ Bridge Host. قد يكون الجهاز خلف نقطة وصول أو سويتش، لذلك لا يُفترض أنه متصل مباشرة بالراوتر.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("لا توجد حالياً أدلة كافية لإسناد الجهاز إلى منفذ أو جار شبكي محدد.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // لماذا؟ — تفسير قابل للقراءة مبني على رموز أسباب موثقة
        SectionCard(stringResource(R.string.nd_explain_title)) {
            if (device.reasons.isNotEmpty()) {
                Text(stringResource(R.string.nd_explain_basis), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                device.reasons.forEach { Text("• " + stringResource(it.label), style = MaterialTheme.typography.bodyMedium) }
            }
            if (device.missing.isNotEmpty()) {
                Text(stringResource(R.string.nd_explain_missing), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                device.missing.forEach { Text("• " + stringResource(it.label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (device.next != NextStep.NONE) {
                Text(stringResource(R.string.nd_explain_next), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(device.next.label), style = MaterialTheme.typography.bodyMedium)
            }
        }

        // الأدلة وكل منها بمصدره وحالته
        SectionCard(stringResource(R.string.nd_evidence_title)) {
            if (device.evidence.isEmpty()) Text(stringResource(R.string.nd_no_evidence), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            device.evidence.forEach { e ->
                Surface(shape = RoundedCornerShape(Dimens.RadiusSM), color = MaterialTheme.colorScheme.surfaceContainer, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Row(Modifier.fillMaxWidth().padding(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                        Column(Modifier.weight(1f)) {
                            Text("${e.proto.code} · ${stringResource(e.field.label)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(e.value ?: stringResource(R.string.nd_not_available), style = MaterialTheme.typography.bodyMedium, fontFamily = if (e.value != null) MgtikMono else null)
                            Text(ageLabel(e.ageMin), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        }
                        MgtikStatusChip(stringResource(e.status.label), e.status.tone())
                    }
                }
            }
        }

        // سجل المحاولات (Timeline)
        SectionCard(stringResource(R.string.nd_attempts_title)) {
            if (device.attempts.isEmpty()) Text(stringResource(R.string.nd_no_attempts), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            device.attempts.forEach { a ->
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Default.Circle, null, Modifier.padding(top = 6.dp).size(8.dp), tint = MaterialTheme.colorScheme.outline)
                    Column(Modifier.weight(1f)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), verticalAlignment = Alignment.CenterVertically) {
                            Text(a.proto.code, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            MgtikStatusChip(stringResource(a.outcome.label), a.outcome.tone())
                        }
                        if (a.detail != null) Text(a.detail, style = MaterialTheme.typography.bodySmall, fontFamily = MgtikMono, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(ageLabel(a.ageMin), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }

        // المعلومات التشغيلية
        SectionCard(stringResource(R.string.nd_ops_title)) {
            KeyValue(stringResource(R.string.nd_first_seen), ageLabel(device.firstSeenMin))
            KeyValue(stringResource(R.string.nd_last_seen), ageLabel(device.lastSeenMin))
            if (device.history.isNotEmpty()) Text(stringResource(R.string.nd_history_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            device.history.forEach { h ->
                Text(
                    "${stringResource(h.kind.label)}: ${h.from ?: "—"} → ${h.to ?: "—"} · ${ageLabel(h.ageMin)}",
                    style = MaterialTheme.typography.bodySmall, fontFamily = MgtikMono
                )
            }
        }
    }
}