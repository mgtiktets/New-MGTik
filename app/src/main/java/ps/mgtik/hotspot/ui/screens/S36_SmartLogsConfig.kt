package ps.mgtik.hotspot.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.logs.ExecState
import ps.mgtik.hotspot.domain.logs.Impact
import ps.mgtik.hotspot.domain.logs.LoggingAction
import ps.mgtik.hotspot.domain.logs.LoggingConfig
import ps.mgtik.hotspot.domain.logs.LoggingOp
import ps.mgtik.hotspot.domain.logs.LoggingPlanner
import ps.mgtik.hotspot.domain.logs.LoggingRule
import ps.mgtik.hotspot.domain.logs.LoggingTemplates
import ps.mgtik.hotspot.domain.logs.LoggingTopics
import ps.mgtik.hotspot.domain.logs.PlanRisk
import ps.mgtik.hotspot.domain.logs.RiskKey
import ps.mgtik.hotspot.domain.logs.TemplateId
import ps.mgtik.hotspot.domain.logs.TopicSupport
import ps.mgtik.hotspot.domain.logs.Tri
import ps.mgtik.hotspot.domain.logs.UmEventCapabilities
import ps.mgtik.hotspot.domain.logs.UmEventKey
import ps.mgtik.hotspot.domain.logs.VerifyStatus
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.theme.LocalMgtikExtendedColors
import ps.mgtik.hotspot.ui.viewmodel.SmartLogsUiState
import ps.mgtik.hotspot.ui.viewmodel.SmartLogsViewModel
import ps.mgtik.hotspot.ui.viewmodel.StagedChange

private enum class ConfigSection(@StringRes val label: Int) {
    RULES(R.string.sl_cfg_rules), ACTIONS(R.string.sl_cfg_actions), TEMPLATES(R.string.sl_cfg_templates), CAPABILITIES(R.string.sl_cfg_capabilities)
}

private data class RuleDraft(val id: String?, val tokens: Set<String>, val action: String, val prefix: String)
private data class ActionDraft(val id: String?, val name: String, val target: String, val props: Map<String, String>)

private val ACTION_TARGETS = listOf("memory", "disk", "echo", "remote")

/** خصائص الوجهات الموثّقة لكل نوع؛ تُقيَّد بوسائط add المكتشفة (`/console/inspect`) إن توفرت. */
private fun propKeys(target: String): List<String> = when (target) {
    "memory" -> listOf("memory-lines")
    "disk" -> listOf("disk-file-name", "disk-lines-per-file", "disk-file-count", "disk-stop-on-full")
    "remote" -> listOf("remote", "remote-port", "src-address", "bsd-syslog", "syslog-facility", "syslog-severity", "syslog-time-format")
    else -> emptyList()
}

@Composable
internal fun ConfigTab(state: SmartLogsUiState, vm: SmartLogsViewModel) {
    var section by rememberSaveable { mutableStateOf(ConfigSection.RULES.name) }
    var ruleDraft by remember { mutableStateOf<RuleDraft?>(null) }
    var actionDraft by remember { mutableStateOf<ActionDraft?>(null) }
    val cur = ConfigSection.valueOf(section)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(Dimens.ScreenHorizontalPadding), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            ConfigSection.values().forEach { s -> FilterChip(selected = cur == s, onClick = { section = s.name }, label = { Text(stringResource(s.label)) }) }
        }
        val cfg = state.config
        if (cfg == null) {
            Column(Modifier.padding(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                if (state.configLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.configErrorRes?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                OutlinedButton(onClick = vm::loadConfig, enabled = !state.configLoading) { Text(stringResource(R.string.sl_retry)) }
            }
        } else when (cur) {
            ConfigSection.RULES -> RulesSection(cfg, vm, onEdit = { ruleDraft = it })
            ConfigSection.ACTIONS -> ActionsSection(cfg, vm, onEdit = { actionDraft = it })
            ConfigSection.TEMPLATES -> TemplatesSection(state, vm)
            ConfigSection.CAPABILITIES -> CapabilitiesSection(state)
        }
    }
    ruleDraft?.let { d -> RuleEditor(d, state, onDismiss = { ruleDraft = null }) { ops -> ruleDraft = null; vm.stageOps(ops) } }
    actionDraft?.let { d -> ActionEditor(d, state, onDismiss = { actionDraft = null }) { ops -> actionDraft = null; vm.stageOps(ops) } }
    state.staged?.let { st -> ChangeSheet(st, state.applying, state.rollbackUnavailable, vm) }
}

// ───────────── القواعد ─────────────

@Composable
private fun RulesSection(cfg: LoggingConfig, vm: SmartLogsViewModel, onEdit: (RuleDraft) -> Unit) {
    val dupes = remember(cfg) { LoggingPlanner.duplicates(cfg).flatten().map { it.id }.toSet() }
    LazyColumn(contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxSize()) {
        item { Button(onClick = { onEdit(RuleDraft(null, emptySet(), cfg.actions.firstOrNull()?.name.orEmpty(), "")) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sl_rule_add)) } }
        item { Text(stringResource(R.string.sl_rules_order_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (dupes.isNotEmpty()) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.sl_rules_duplicates_fmt, dupes.size), modifier = Modifier.padding(Dimens.SpaceMD), style = MaterialTheme.typography.bodySmall)
            }
        }
        items(cfg.rules, key = { it.id }) { r -> RuleCard(r, cfg, r.id in dupes, vm, onEdit) }
    }
}

@Composable
private fun RuleCard(r: LoggingRule, cfg: LoggingConfig, duplicate: Boolean, vm: SmartLogsViewModel, onEdit: (RuleDraft) -> Unit) {
    val overlap = remember(r, cfg) { LoggingPlanner.overlapping(cfg, r.topics, r.action, exceptId = r.id).isNotEmpty() && !r.disabled }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            val functional = LoggingTopics.functional(r.topics)
            val levels = LoggingTopics.levels(r.topics)
            Text(stringResource(R.string.sl_rule_topics_fmt, functional.joinToString(", ").ifBlank { "—" }), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.sl_rule_levels_fmt, levels.joinToString(", ").ifBlank { "—" }), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.sl_rule_action_fmt, r.action) + (if (r.prefix.isNotBlank()) "  •  " + stringResource(R.string.sl_rule_prefix_fmt, r.prefix) else ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (r.disabled) Text(stringResource(R.string.sl_rule_disabled), style = MaterialTheme.typography.labelMedium, color = LocalMgtikExtendedColors.current.warning)
            if (duplicate) Text(stringResource(R.string.sl_rule_duplicate), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            if (overlap) Text(stringResource(R.string.sl_rule_overlap), style = MaterialTheme.typography.labelMedium, color = LocalMgtikExtendedColors.current.warning)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { onEdit(RuleDraft(r.id, r.topics.toSet(), r.action, r.prefix)) }) { Text(stringResource(R.string.sl_edit)) }
                TextButton(onClick = { vm.stageOps(listOf(LoggingOp.SetRule(r.id, mapOf("disabled" to if (r.disabled) "no" else "yes")))) }) {
                    Text(stringResource(if (r.disabled) R.string.sl_enable else R.string.sl_disable))
                }
                TextButton(onClick = { vm.stageOps(listOf(LoggingOp.RemoveRule(r.id))) }) { Text(stringResource(R.string.sl_delete), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuleEditor(d: RuleDraft, state: SmartLogsUiState, onDismiss: () -> Unit, onSave: (List<LoggingOp>) -> Unit) {
    val cfg = state.config ?: return
    val caps = state.caps
    var tokens by remember(d) { mutableStateOf(d.tokens) }
    var action by remember(d) { mutableStateOf(d.action) }
    var prefix by remember(d) { mutableStateOf(d.prefix) }
    val functional = remember(caps, d) { ((caps?.selectableFunctional() ?: LoggingTopics.DOCUMENTED) + d.tokens.filter { !LoggingTopics.isLevel(it) && !LoggingTopics.isNegated(it) }).distinct().sorted() }
    val negated = d.tokens.filter { LoggingTopics.isNegated(it) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceXXL), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(if (d.id == null) R.string.sl_rule_add else R.string.sl_rule_edit), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.sl_topic_vs_level), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.sl_topics_label), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                functional.forEach { t ->
                    val unverified = caps?.support(t) == TopicSupport.DOCUMENTED
                    FilterChip(selected = t in tokens, onClick = { tokens = if (t in tokens) tokens - t else tokens + t }, label = { Text(if (unverified) "$t ؟" else t) })
                }
                negated.forEach { t -> FilterChip(selected = t in tokens, onClick = { tokens = if (t in tokens) tokens - t else tokens + t }, label = { Text(t) }) }
            }
            Text(stringResource(R.string.sl_topic_unverified_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.sl_levels_label), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                LoggingTopics.LEVELS.forEach { l -> FilterChip(selected = l in tokens, onClick = { tokens = if (l in tokens) tokens - l else tokens + l }, label = { Text(l) }) }
            }
            Text(stringResource(R.string.sl_action_label), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                cfg.actions.forEach { a -> FilterChip(selected = action == a.name, onClick = { action = a.name }, label = { Text("${a.name} (${a.target})") }) }
            }
            OutlinedTextField(value = prefix, onValueChange = { prefix = it }, label = { Text(stringResource(R.string.sl_prefix_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(
                onClick = {
                    val list = tokens.toList()
                    val ops: List<LoggingOp> = if (d.id == null) listOf(LoggingOp.AddRule(list, action, prefix.trim()))
                    else {
                        val changed = buildMap {
                            if (tokens != d.tokens) put("topics", LoggingTopics.csv(list))
                            if (action != d.action) put("action", action)
                            if (prefix.trim() != d.prefix.trim()) put("prefix", prefix.trim())
                        }
                        if (changed.isEmpty()) emptyList() else listOf(LoggingOp.SetRule(d.id, changed))
                    }
                    if (ops.isEmpty()) onDismiss() else onSave(ops)
                },
                enabled = tokens.isNotEmpty() && action.isNotBlank(), modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.sl_preview_changes)) }
        }
    }
}

// ───────────── الوجهات ─────────────

@StringRes private fun targetImpactRes(t: String) = when (t) {
    "memory" -> R.string.sl_impact_memory
    "disk" -> R.string.sl_impact_disk
    "echo" -> R.string.sl_impact_echo
    else -> R.string.sl_impact_remote
}

@Composable
private fun ActionsSection(cfg: LoggingConfig, vm: SmartLogsViewModel, onEdit: (ActionDraft) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxSize()) {
        item { Button(onClick = { onEdit(ActionDraft(null, "", "memory", emptyMap())) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sl_action_add)) } }
        items(cfg.actions, key = { it.id }) { a -> ActionCard(a, cfg, vm, onEdit) }
    }
}

@Composable
private fun ActionCard(a: LoggingAction, cfg: LoggingConfig, vm: SmartLogsViewModel, onEdit: (ActionDraft) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
            Text("${a.name} (${a.target})" + if (a.isDefault) "  •  " + stringResource(R.string.sl_action_default) else "", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.sl_action_used_fmt, cfg.rulesUsing(a.name).size), style = MaterialTheme.typography.bodySmall)
            a.props.entries.sortedBy { it.key }.forEach { (k, v) -> Text("$k = $v", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(stringResource(targetImpactRes(a.target)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            Row {
                TextButton(onClick = { onEdit(ActionDraft(a.id, a.name, a.target, a.props)) }) { Text(stringResource(R.string.sl_edit)) }
                TextButton(onClick = { vm.stageOps(listOf(LoggingOp.RemoveAction(a.id, a.name))) }) { Text(stringResource(R.string.sl_delete), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionEditor(d: ActionDraft, state: SmartLogsUiState, onDismiss: () -> Unit, onSave: (List<LoggingOp>) -> Unit) {
    val addArgs = state.caps?.addActionArgs
    var name by remember(d) { mutableStateOf(d.name) }
    var target by remember(d) { mutableStateOf(d.target) }
    var values by remember(d) { mutableStateOf(d.props) }
    val keys = remember(target, addArgs, d) {
        (propKeys(target).filter { addArgs == null || it in addArgs } + d.props.keys.filter { it in propKeys(target) }).distinct()
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceXXL), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(if (d.id == null) R.string.sl_action_add else R.string.sl_action_edit), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(value = name, onValueChange = { name = it }, enabled = d.id == null, label = { Text(stringResource(R.string.sl_action_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (d.id == null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                ACTION_TARGETS.forEach { t -> FilterChip(selected = target == t, onClick = { target = t; values = emptyMap() }, label = { Text(t) }) }
            }
            Text(stringResource(targetImpactRes(target)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (addArgs == null) Text(stringResource(R.string.sl_props_unverified), style = MaterialTheme.typography.labelSmall, color = LocalMgtikExtendedColors.current.warning)
            keys.forEach { k ->
                OutlinedTextField(value = values[k].orEmpty(), onValueChange = { values = values + (k to it) }, label = { Text(k) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            Button(
                onClick = {
                    val ops: List<LoggingOp> = if (d.id == null) listOf(LoggingOp.AddAction(name.trim(), target, values.filterValues { it.isNotBlank() }.filterKeys { it in keys }))
                    else {
                        val changed = values.filter { (k, v) -> k in keys && v.isNotBlank() && !LoggingPlanner.valuesEqual(k, d.props[k], v) }
                        if (changed.isEmpty()) emptyList() else listOf(LoggingOp.SetAction(d.id, d.name, changed))
                    }
                    if (ops.isEmpty()) onDismiss() else onSave(ops)
                },
                enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.sl_preview_changes)) }
        }
    }
}

// ───────────── القوالب ─────────────

private fun tplNameRes(id: TemplateId) = when (id) {
    TemplateId.BASIC -> R.string.sl_tpl_basic
    TemplateId.TROUBLESHOOTING -> R.string.sl_tpl_troubleshooting
    TemplateId.HOTSPOT_MONITORING -> R.string.sl_tpl_hotspot
    TemplateId.UM_MONITORING -> R.string.sl_tpl_um
    TemplateId.AUTH_AUDIT -> R.string.sl_tpl_auth
    TemplateId.ADVANCED_DIAGNOSTICS -> R.string.sl_tpl_advanced
    TemplateId.STORAGE_OPTIMIZATION -> R.string.sl_tpl_storage
}

private fun tplDescRes(id: TemplateId) = when (id) {
    TemplateId.BASIC -> R.string.sl_tpl_basic_desc
    TemplateId.TROUBLESHOOTING -> R.string.sl_tpl_troubleshooting_desc
    TemplateId.HOTSPOT_MONITORING -> R.string.sl_tpl_hotspot_desc
    TemplateId.UM_MONITORING -> R.string.sl_tpl_um_desc
    TemplateId.AUTH_AUDIT -> R.string.sl_tpl_auth_desc
    TemplateId.ADVANCED_DIAGNOSTICS -> R.string.sl_tpl_advanced_desc
    TemplateId.STORAGE_OPTIMIZATION -> R.string.sl_tpl_storage_desc
}

private fun warnRes(key: String): Int? = when (key) {
    "warn_firewall_volume" -> R.string.sl_warn_firewall_volume
    "warn_um_native_not_controllable" -> R.string.sl_warn_um_native
    "warn_auth_depends_on_messages" -> R.string.sl_warn_auth_messages
    "warn_debug_heavy" -> R.string.sl_warn_debug_heavy
    "warn_debug_memory_wrap" -> R.string.sl_warn_debug_wrap
    "warn_no_disk_debug" -> R.string.sl_warn_no_disk_debug
    "warn_lowers_history" -> R.string.sl_warn_lowers_history
    "warn_review_debug_rules" -> R.string.sl_warn_review_debug
    else -> null
}

@StringRes private fun impactRes(i: Impact) = when (i) {
    Impact.NONE -> R.string.sl_impact_none
    Impact.LOW -> R.string.sl_impact_low
    Impact.MEDIUM -> R.string.sl_impact_medium
    Impact.HIGH -> R.string.sl_impact_high
}

@Composable
private fun TemplatesSection(state: SmartLogsUiState, vm: SmartLogsViewModel) {
    val caps = state.caps
    LazyColumn(contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxSize()) {
        item { Text(stringResource(R.string.sl_tpl_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (caps == null) { item { Text(stringResource(R.string.sl_tpl_need_config), style = MaterialTheme.typography.bodySmall) }; return@LazyColumn }
        items(TemplateId.values().toList(), key = { it.name }) { id ->
            val p = remember(id, caps) { LoggingTemplates.build(id, caps) }
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Text(stringResource(tplNameRes(id)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(stringResource(tplDescRes(id)), style = MaterialTheme.typography.bodySmall)
                    val topics = p.rules.flatMap { LoggingTopics.functional(it.topics) }.distinct()
                    val levels = p.rules.flatMap { LoggingTopics.levels(it.topics) }.distinct()
                    if (topics.isNotEmpty()) Text(stringResource(R.string.sl_rule_topics_fmt, topics.joinToString(", ")), style = MaterialTheme.typography.labelMedium)
                    if (levels.isNotEmpty()) Text(stringResource(R.string.sl_rule_levels_fmt, levels.joinToString(", ")), style = MaterialTheme.typography.labelMedium)
                    Text(stringResource(R.string.sl_tpl_action_fmt, p.action ?: stringResource(R.string.sl_tpl_no_action)), style = MaterialTheme.typography.labelMedium)
                    Text(stringResource(R.string.sl_tpl_impact_fmt, stringResource(impactRes(p.storage)), stringResource(impactRes(p.perf))), style = MaterialTheme.typography.labelMedium)
                    p.unverified.takeIf { it.isNotEmpty() }?.let { Text(stringResource(R.string.sl_tpl_unverified_fmt, it.joinToString(", ")), style = MaterialTheme.typography.labelSmall, color = LocalMgtikExtendedColors.current.warning) }
                    p.warningKeys.forEach { k -> warnRes(k)?.let { Text("⚠ " + stringResource(it), style = MaterialTheme.typography.labelSmall, color = LocalMgtikExtendedColors.current.warning) } }
                    OutlinedButton(onClick = { vm.stageTemplate(id) }, enabled = p.rules.isNotEmpty() || p.actionChanges.isNotEmpty()) { Text(stringResource(R.string.sl_preview_changes)) }
                }
            }
        }
    }
}

// ───────────── القدرات ─────────────

@Composable
private fun CapabilitiesSection(state: SmartLogsUiState) {
    val caps = state.caps
    val umObserved = caps?.observedTopics?.any { it.contains("user-manager") } == true
    val matrix = remember(umObserved) { UmEventCapabilities.matrix(umObserved) }
    LazyColumn(contentPadding = PaddingValues(Dimens.ScreenHorizontalPadding), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxSize()) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                    Text(stringResource(R.string.sl_caps_router_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (caps == null) Text(stringResource(R.string.sl_tpl_need_config), style = MaterialTheme.typography.bodySmall) else {
                        Text(stringResource(R.string.sl_caps_observed_fmt, caps.observedTopics.sorted().joinToString(", ").ifBlank { "—" }), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.sl_caps_rule_args_fmt, caps.addRuleArgs?.sorted()?.joinToString(", ") ?: stringResource(R.string.sl_caps_unavailable)), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.sl_caps_action_args_fmt, caps.addActionArgs?.sorted()?.joinToString(", ") ?: stringResource(R.string.sl_caps_unavailable)), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.sl_caps_observed_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Text(stringResource(R.string.sl_matrix_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold) }
        item { Text(stringResource(R.string.sl_matrix_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(matrix, key = { it.key.name }) { row ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                    Text(stringResource(umKeyRes(row.key)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    CapLine(R.string.sl_cap_um_log, row.readableInUmLog)
                    CapLine(R.string.sl_cap_sys_log, row.readableInSystemLog)
                    CapLine(R.string.sl_cap_controllable, row.controllable)
                    CapLine(R.string.sl_cap_historical, row.historical)
                    CapLine(R.string.sl_cap_future, row.needsFutureLogging)
                }
            }
        }
    }
}

@StringRes private fun umKeyRes(k: UmEventKey) = when (k) {
    UmEventKey.AUTH_OK -> R.string.sl_um_auth_ok
    UmEventKey.AUTH_FAIL -> R.string.sl_um_auth_fail
    UmEventKey.ACCOUNTING -> R.string.sl_um_accounting
    UmEventKey.SESSIONS -> R.string.sl_um_sessions
    UmEventKey.EXPIRY -> R.string.sl_um_expiry
    UmEventKey.USER_ADMIN -> R.string.sl_um_user_admin
    UmEventKey.PAYMENTS -> R.string.sl_um_payments
    UmEventKey.APP_OPERATIONS -> R.string.sl_um_app_ops
}

@Composable
private fun CapLine(@StringRes label: Int, v: Tri) {
    val (sym, res) = when (v) { Tri.YES -> "✓" to R.string.sl_tri_yes; Tri.NO -> "✗" to R.string.sl_tri_no; Tri.UNVERIFIED -> "؟" to R.string.sl_tri_unverified }
    Text("${stringResource(label)}: $sym ${stringResource(res)}", style = MaterialTheme.typography.bodySmall, color = if (v == Tri.UNVERIFIED) LocalMgtikExtendedColors.current.warning else MaterialTheme.colorScheme.onSurface)
}

// ───────────── معاينة وتطبيق ─────────────

private fun ruleLine(r: LoggingRule) = "${LoggingTopics.csv(r.topics)} → ${r.action}" + (if (r.prefix.isNotBlank()) " [${r.prefix}]" else "") + (if (r.disabled) " (disabled)" else "")
private fun actionLine(a: LoggingAction) = "${a.name} (${a.target}) " + a.props.entries.sortedBy { it.key }.joinToString(", ") { "${it.key}=${it.value}" }

/** (الحالي، المقترح) نصياً لكل عملية؛ null = لا شيء. */
private fun describe(op: LoggingOp, before: LoggingConfig): Pair<String?, String?> = when (op) {
    is LoggingOp.AddRule -> null to (LoggingTopics.csv(op.topics) + " → " + op.action + (if (op.prefix.isNotBlank()) " [${op.prefix}]" else ""))
    is LoggingOp.SetRule -> before.rules.firstOrNull { it.id == op.id }.let { r ->
        r?.let(::ruleLine) to (r?.let { old ->
            val topics = op.props["topics"] ?: LoggingTopics.csv(old.topics)
            val action = op.props["action"] ?: old.action
            val prefix = op.props["prefix"] ?: old.prefix
            val disabled = op.props["disabled"]?.let { it == "yes" || it == "true" } ?: old.disabled
            "$topics → $action" + (if (prefix.isNotBlank()) " [$prefix]" else "") + (if (disabled) " (disabled)" else "")
        })
    }
    is LoggingOp.RemoveRule -> before.rules.firstOrNull { it.id == op.id }?.let(::ruleLine) to null
    is LoggingOp.AddAction -> null to (op.name + " (" + op.target + ") " + op.props.entries.joinToString(", ") { "${it.key}=${it.value}" })
    is LoggingOp.SetAction -> before.actions.firstOrNull { it.id == op.id }.let { a ->
        a?.let(::actionLine) to (op.name + ": " + op.props.entries.joinToString(", ") { "${it.key}: ${a?.props?.get(it.key) ?: "—"} → ${it.value}" })
    }
    is LoggingOp.RemoveAction -> before.actions.firstOrNull { it.id == op.id }?.let(::actionLine) to null
}

@StringRes private fun riskRes(k: RiskKey) = when (k) {
    RiskKey.OVERLAP -> R.string.sl_risk_overlap
    RiskKey.DEBUG_ENABLED -> R.string.sl_risk_debug
    RiskKey.DISK_TARGET -> R.string.sl_risk_disk
    RiskKey.LOWERS_HISTORY -> R.string.sl_risk_lowers_history
    RiskKey.REMOVES_RULE -> R.string.sl_risk_removes_rule
    RiskKey.UNVERIFIED_TOPIC -> R.string.sl_risk_unverified_topic
    RiskKey.EMPTY_TOPICS -> R.string.sl_risk_empty_topics
    RiskKey.UNKNOWN_ACTION -> R.string.sl_risk_unknown_action
    RiskKey.DUPLICATE_ACTION -> R.string.sl_risk_duplicate_action
    RiskKey.BAD_TARGET -> R.string.sl_risk_bad_target
    RiskKey.REMOTE_NEEDS_ADDRESS -> R.string.sl_risk_remote_address
    RiskKey.ACTION_IN_USE -> R.string.sl_risk_action_in_use
    RiskKey.DEFAULT_ACTION -> R.string.sl_risk_default_action
    RiskKey.STALE_REFERENCE -> R.string.sl_risk_stale
}

@StringRes private fun execRes(s: ExecState) = when (s) {
    ExecState.PENDING -> R.string.sl_exec_pending
    ExecState.APPLYING -> R.string.sl_exec_applying
    ExecState.VERIFIED -> R.string.sl_exec_verified
    ExecState.FAILED -> R.string.sl_exec_failed
    ExecState.NEEDS_REVIEW -> R.string.sl_exec_needs_review
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangeSheet(st: StagedChange, applying: Boolean, rollbackUnavailable: Boolean, vm: SmartLogsViewModel) {
    var confirmRemovals by remember(st.changeSet) { mutableStateOf(false) }
    val cs = st.changeSet
    ModalBottomSheet(onDismissRequest = { if (!applying) vm.cancelStaged() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceXXL), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(st.templateId?.let { tplNameRes(it) } ?: R.string.sl_manual_change), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.sl_exec_state_fmt, stringResource(execRes(st.exec))), style = MaterialTheme.typography.labelLarge,
                color = when (st.exec) { ExecState.VERIFIED -> LocalMgtikExtendedColors.current.success; ExecState.FAILED -> MaterialTheme.colorScheme.error; ExecState.NEEDS_REVIEW -> LocalMgtikExtendedColors.current.warning; else -> MaterialTheme.colorScheme.onSurface })
            if (applying) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (cs.isEmpty) Text(stringResource(R.string.sl_nothing_to_change), style = MaterialTheme.typography.bodyMedium)

            // الحالي مقابل المقترح
            cs.ops.forEach { op ->
                val (cur, prop) = describe(op, st.before)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                        Text(stringResource(opKindRes(op)), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.sl_current_fmt, cur ?: "—"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.sl_proposed_fmt, prop ?: stringResource(R.string.sl_removed)), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (cs.alreadyPresent.isNotEmpty()) Text(stringResource(R.string.sl_already_present_fmt, cs.alreadyPresent.joinToString(" | ")), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (st.droppedTopics.isNotEmpty()) Text(stringResource(R.string.sl_dropped_fmt, st.droppedTopics.joinToString(" | ")), style = MaterialTheme.typography.labelSmall, color = LocalMgtikExtendedColors.current.warning)
            if (!cs.isEmpty) Text(stringResource(R.string.sl_tpl_impact_fmt, stringResource(impactRes(cs.storage)), stringResource(impactRes(cs.perf))), style = MaterialTheme.typography.labelMedium)
            cs.errors.forEach { RiskLine(it, error = true) }
            cs.warnings.forEach { RiskLine(it, error = false) }

            if (cs.hasRemovals && !st.finished) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                Switch(checked = confirmRemovals, onCheckedChange = { confirmRemovals = it })
                Text(stringResource(R.string.sl_confirm_removals), style = MaterialTheme.typography.bodySmall)
            }

            // نتيجة التحقق بعد إعادة القراءة
            if (st.finished) {
                Text(stringResource(R.string.sl_verify_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                st.failMessage?.let { Text(stringResource(R.string.sl_fail_fmt, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                st.verifications.forEach { v ->
                    val sym = when (v.status) { VerifyStatus.VERIFIED -> "✓"; VerifyStatus.MISSING -> "✗"; VerifyStatus.MISMATCH -> "!" }
                    Text("$sym ${stringResource(opKindRes(v.op))}" + (v.detail?.let { " — $it" } ?: ""), style = MaterialTheme.typography.bodySmall,
                        color = if (v.status == VerifyStatus.VERIFIED) LocalMgtikExtendedColors.current.success else MaterialTheme.colorScheme.error)
                }
            }
            if (rollbackUnavailable) Text(stringResource(R.string.sl_rollback_unavailable), style = MaterialTheme.typography.labelMedium, color = LocalMgtikExtendedColors.current.warning)
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                if (vm.canRollback(st)) OutlinedButton(onClick = vm::stageRollback, enabled = !applying) { Text(stringResource(R.string.sl_rollback)) }
                if (!st.finished) Button(
                    onClick = { vm.applyStaged(confirmRemovals) },
                    enabled = cs.canApply && !applying && (!cs.hasRemovals || confirmRemovals)
                ) { Text(stringResource(R.string.sl_apply)) }
                OutlinedButton(onClick = vm::cancelStaged, enabled = !applying) { Text(stringResource(if (st.finished) R.string.sl_close else R.string.sl_cancel)) }
            }
        }
    }
}

@StringRes private fun opKindRes(op: LoggingOp) = when (op) {
    is LoggingOp.AddRule -> R.string.sl_op_add_rule
    is LoggingOp.SetRule -> R.string.sl_op_set_rule
    is LoggingOp.RemoveRule -> R.string.sl_op_remove_rule
    is LoggingOp.AddAction -> R.string.sl_op_add_action
    is LoggingOp.SetAction -> R.string.sl_op_set_action
    is LoggingOp.RemoveAction -> R.string.sl_op_remove_action
}

@Composable
private fun RiskLine(r: PlanRisk, error: Boolean) {
    Text((if (error) "✗ " else "⚠ ") + stringResource(riskRes(r.key), r.detail), style = MaterialTheme.typography.labelMedium,
        color = if (error) MaterialTheme.colorScheme.error else LocalMgtikExtendedColors.current.warning)
}
