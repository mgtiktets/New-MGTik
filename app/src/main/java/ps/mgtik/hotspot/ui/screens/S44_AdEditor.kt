package ps.mgtik.hotspot.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.advertising.*
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.AdDraft

private enum class EditorTab(@StringRes val label: Int) {
    CONTENT(R.string.ads_tab_content), DESIGN(R.string.ads_tab_design), ACTIONS(R.string.ads_tab_actions),
    BEHAVIOR(R.string.ads_tab_behavior), RULES(R.string.ads_tab_rules)
}

/**
 * محرر الإعلان. أربع طبقات منفصلة في تبويبات: المحتوى | التصميم (القالب+المظهر) | الإجراءات | السلوك | قواعد العرض.
 * المسودة [AdDraft] غير قابلة للتعديل؛ كل تغيير ينتج نسخة جديدة تُعاد معاينتها فوراً، ولا يُحفظ شيء قبل اجتياز المدقق.
 */
@Composable
internal fun AdEditor(
    initial: AdDraft,
    isNew: Boolean,
    installed: Boolean,
    busy: Boolean,
    onSave: (AdDraft, Boolean) -> Unit,
    onSaveTemplate: (AdDraft) -> Unit,
    onChangeTemplate: (AdDraft) -> Unit
) {
    var draft by remember { mutableStateOf(initial) }
    var tab by rememberSaveable { mutableStateOf(EditorTab.CONTENT) }
    var showPreview by rememberSaveable { mutableStateOf(true) }
    val spec = draft.spec

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        OutlinedTextField(
            value = draft.name, onValueChange = { draft = draft.copy(name = it.take(AdLimits.MAX_NAME)) },
            label = { Text(stringResource(R.string.ads_f_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Text(stringResource(kindRes(spec.kind)) + " \u2022 " + stringResource(placementRes(spec.placement)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        // معاينة حيّة قبل النشر
        Row(verticalAlignment = Alignment.CenterVertically) {
            StyleSectionTitle(R.string.ads_preview_title)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { showPreview = !showPreview }) { Text(stringResource(if (showPreview) R.string.ads_preview_hide else R.string.ads_preview_show)) }
        }
        if (showPreview) {
            val html = draft.previewHtml()
            if (html != null) AdPreviewPanel(html) else Text(stringResource(R.string.ads_preview_invalid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        draft.issues.distinct().forEach { Text("\u2022 " + stringResource(issueRes(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        AdvisorWarnings(draft.warnings)

        ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 0.dp) {
            EditorTab.values().forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(stringResource(t.label)) }) }
        }

        when (tab) {
            EditorTab.CONTENT -> ContentTab(draft) { draft = it }
            EditorTab.DESIGN -> DesignTab(draft, { draft = it }, onChangeTemplate = { onChangeTemplate(draft) })
            EditorTab.ACTIONS -> ActionsTab(draft) { draft = it }
            EditorTab.BEHAVIOR -> BehaviorTab(draft) { draft = it }
            EditorTab.RULES -> RulesTab(draft) { draft = it }
        }

        // ملخص السلوك بصياغة بشرية
        BehaviorSummary(spec)

        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { onSave(draft, false) }, enabled = draft.isValid && !busy, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.ads_save_local))
            }
            Button(onClick = { onSave(draft, true) }, enabled = draft.isValid && !busy, modifier = Modifier.weight(1f)) {
                Text(stringResource(if (installed) R.string.ads_save_update else R.string.ads_save_install))
            }
        }
        TextButton(onClick = { onSaveTemplate(draft) }, enabled = draft.isValid && !busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.ads_save_as_template))
        }
        if (isNew && !installed) Text(stringResource(R.string.ads_editor_note_new), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Dimens.SpaceMD))
    }
}

@Composable
private fun BehaviorSummary(spec: AdSpec) {
    val b = spec.behavior; val r = spec.rules
    val parts = mutableListOf<String>()
    parts += stringResource(R.string.ads_sum_delay, b.showDelaySeconds)
    if (b.autoCloseSeconds > 0) parts += stringResource(R.string.ads_sum_autoclose, b.autoCloseSeconds)
    parts += stringResource(closeButtonRes(b.closeButton))
    parts += stringResource(freqRes(r.frequency))
    if (r.maxTotalViews > 0) parts += stringResource(R.string.ads_sum_max_views, r.maxTotalViews)
    if (r.reappear.trigger != ReappearTrigger.NONE) parts += stringResource(triggerRes(r.reappear.trigger))
    if (!r.schedule.isUnrestricted) parts += stringResource(R.string.ads_sum_scheduled)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StyleSectionTitle(R.string.ads_sum_title)
            Text(parts.joinToString(" \u2022 "), style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ───────────────────────── المحتوى ─────────────────────────

@Composable
internal fun AdTextField(@StringRes label: Int, value: String, max: Int, singleLine: Boolean = true, minLines: Int = 1, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.take(max)) }, label = { Text(stringResource(label)) },
        singleLine = singleLine, minLines = minLines, modifier = Modifier.fillMaxWidth(),
        supportingText = { Text(value.length.toString() + "/" + max) }
    )
}

@Composable
private fun ContentTab(d: AdDraft, set: (AdDraft) -> Unit) {
    val c = d.spec.content
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        if (d.spec.kind == AdKind.TICKER) {
            StyleSectionTitle(R.string.ads_f_messages)
            Text(stringResource(R.string.ads_f_messages_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val list = c.messages.ifEmpty { listOf("") }
            list.forEachIndexed { i, m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = m, onValueChange = { v ->
                            set(if (c.messages.isEmpty()) d.content { it.copy(messages = listOf(v.take(AdLimits.MAX_MESSAGE))) } else d.setMessage(i, v.take(AdLimits.MAX_MESSAGE)))
                        },
                        label = { Text(stringResource(R.string.ads_f_message_n, i + 1)) }, modifier = Modifier.weight(1f)
                    )
                    if (list.size > 1) TextButton(onClick = { set(d.removeMessage(i)) }) { Text(stringResource(R.string.ads_remove_item)) }
                }
            }
            if (list.size < AdLimits.MAX_MESSAGES) OutlinedButton(onClick = { set(if (c.messages.isEmpty()) d.content { it.copy(messages = listOf("", "")) } else d.addMessage()) }) {
                Text(stringResource(R.string.ads_add_message))
            }
        } else {
            AdTextField(R.string.ads_f_title, c.title, AdLimits.MAX_TITLE) { v -> set(d.content { it.copy(title = v) }) }
            AdTextField(R.string.ads_f_text, c.text, AdLimits.MAX_TEXT, singleLine = false, minLines = 3) { v -> set(d.content { it.copy(text = v) }) }
            AdTextField(R.string.ads_f_image, c.imageUrl.orEmpty(), AdLimits.MAX_URL) { v -> set(d.content { it.copy(imageUrl = v.ifBlank { null }) }) }
            Text(stringResource(R.string.ads_f_icon), style = MaterialTheme.typography.bodySmall)
            ChipLine {
                AdIcon.values().forEach { ic ->
                    FilterChip(selected = c.icon == ic, onClick = { set(d.content { it.copy(icon = ic) }) }, label = { Text(stringResource(iconRes(ic))) })
                }
            }
            AdTextField(R.string.ads_f_details, c.details, AdLimits.MAX_DETAILS, singleLine = false, minLines = 3) { v -> set(d.content { it.copy(details = v) }) }
        }
    }
}

// ───────────────────────── التصميم ─────────────────────────

@Composable
private fun DesignTab(d: AdDraft, set: (AdDraft) -> Unit, onChangeTemplate: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        OutlinedButton(onClick = onChangeTemplate, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ads_change_template)) }
        StyleSectionTitle(R.string.ads_f_placement)
        ChipLine {
            d.spec.kind.placements.forEach { p ->
                FilterChip(selected = d.spec.placement == p, onClick = { set(d.placement(p)) }, label = { Text(stringResource(placementRes(p))) })
            }
        }
        AppearanceEditor(d.spec.kind, d.spec.appearance) { a -> set(d.appearance { a }) }
    }
}

// ───────────────────────── الإجراءات ─────────────────────────

@Composable
private fun ActionsTab(d: AdDraft, set: (AdDraft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        Text(stringResource(R.string.ads_actions_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        d.spec.actions.forEachIndexed { i, a -> ActionCard(d, a, i, d.spec.actions.size, set) }
        if (d.spec.actions.size < AdLimits.MAX_ACTIONS) {
            StyleSectionTitle(R.string.ads_add_action)
            ChipLine {
                AdActionType.values().forEach { t ->
                    val label = stringResource(actionDefaultLabelRes(t))
                    FilterChip(selected = false, onClick = { set(d.addAction(t, label)) }, label = { Text(stringResource(actionTypeRes(t))) })
                }
            }
        }
    }
}

private val HIDE_PRESETS = listOf(60, 1440, 10080, 0)

@Composable
private fun ActionCard(d: AdDraft, a: AdAction, index: Int, count: Int, set: (AdDraft) -> Unit) {
    fun upd(f: (AdAction) -> AdAction) = set(d.updateAction(a.id, f))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(actionTypeRes(a.type)), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { set(d.moveAction(a.id, -1)) }, enabled = index > 0) { Text("\u2191") }
                TextButton(onClick = { set(d.moveAction(a.id, 1)) }, enabled = index < count - 1) { Text("\u2193") }
                TextButton(onClick = { set(d.removeAction(a.id)) }) { Text(stringResource(R.string.ads_remove_item)) }
            }
            AdTextField(R.string.ads_a_label, a.label, AdLimits.MAX_LABEL) { v -> upd { it.copy(label = v) } }
            Text(stringResource(R.string.ads_a_look), style = MaterialTheme.typography.bodySmall)
            ChipLine {
                AdActionLook.values().forEach { l ->
                    FilterChip(selected = a.look == l, onClick = { upd { it.copy(look = l) } }, label = { Text(stringResource(lookRes(l))) })
                }
            }
            when (a.type) {
                AdActionType.LINK, AdActionType.LEARN_MORE -> {
                    OutlinedTextField(
                        value = a.url.orEmpty(), onValueChange = { v -> upd { it.copy(url = v.take(AdLimits.MAX_URL).ifBlank { if (a.type == AdActionType.LEARN_MORE) null else "" }) } },
                        label = { Text(stringResource(if (a.type == AdActionType.LINK) R.string.ads_a_url else R.string.ads_a_url_optional)) },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth()
                    )
                    if (a.type == AdActionType.LEARN_MORE) Text(stringResource(R.string.ads_a_learn_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!a.url.isNullOrBlank()) SwitchLine(R.string.ads_a_new_tab, a.newTab) { v -> upd { it.copy(newTab = v) } }
                }
                AdActionType.CALL, AdActionType.WHATSAPP -> {
                    OutlinedTextField(
                        value = a.phone.orEmpty(), onValueChange = { v -> upd { it.copy(phone = v.take(20)) } },
                        label = { Text(stringResource(R.string.ads_a_phone)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth()
                    )
                    if (a.type == AdActionType.WHATSAPP) AdTextField(R.string.ads_a_message, a.message.orEmpty(), 300) { v -> upd { it.copy(message = v) } }
                }
                AdActionType.HIDE -> {
                    Text(stringResource(R.string.ads_a_hide_for), style = MaterialTheme.typography.bodySmall)
                    ChipLine {
                        HIDE_PRESETS.forEach { m ->
                            FilterChip(selected = a.hideMinutes == m, onClick = { upd { it.copy(hideMinutes = m) } }, label = { Text(hideLabel(m)) })
                        }
                    }
                }
                AdActionType.CLOSE -> Unit
            }
            if (a.type != AdActionType.CLOSE && a.type != AdActionType.HIDE && !(a.type == AdActionType.LEARN_MORE && a.url.isNullOrBlank())) {
                SwitchLine(R.string.ads_a_close_after, a.closeAfter) { v -> upd { it.copy(closeAfter = v) } }
            }
            IntSlider(R.string.ads_a_reveal, a.revealAfterSeconds, AdLimits.ACTION_REVEAL, { v -> upd { it.copy(revealAfterSeconds = v) } }, "s")
        }
    }
}

@Composable
private fun hideLabel(minutes: Int): String = when (minutes) {
    0 -> stringResource(R.string.ads_hide_until_reset)
    60 -> stringResource(R.string.ads_hide_1h)
    1440 -> stringResource(R.string.ads_hide_1d)
    10080 -> stringResource(R.string.ads_hide_1w)
    else -> minutes.toString() + " min"
}

// ───────────────────────── السلوك ─────────────────────────

@Composable
private fun BehaviorTab(d: AdDraft, set: (AdDraft) -> Unit) {
    val b = d.spec.behavior
    fun upd(f: (AdBehavior) -> AdBehavior) = set(d.behavior(f))
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        StyleSectionTitle(R.string.ads_beh_timing)
        IntSlider(R.string.ads_beh_delay, b.showDelaySeconds, AdLimits.SHOW_DELAY, { v -> upd { it.copy(showDelaySeconds = v) } }, "s")
        IntSlider(R.string.ads_beh_autoclose, b.autoCloseSeconds, AdLimits.AUTO_CLOSE, { v -> upd { it.copy(autoCloseSeconds = v) } }, "s")
        Text(stringResource(R.string.ads_beh_autoclose_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (b.autoCloseSeconds > 0) {
            SwitchLine(R.string.ads_beh_countdown, b.showCountdown) { v -> upd { it.copy(showCountdown = v) } }
            SwitchLine(R.string.ads_beh_hover_pause, b.pauseOnHover) { v -> upd { it.copy(pauseOnHover = v) } }
        }

        StyleSectionTitle(R.string.ads_beh_dismiss)
        Text(stringResource(R.string.ads_beh_close_button), style = MaterialTheme.typography.bodySmall)
        ChipLine {
            CloseButton.values().forEach { c ->
                FilterChip(selected = b.closeButton == c, onClick = { upd { it.copy(closeButton = c) } }, label = { Text(stringResource(closeButtonRes(c))) })
            }
        }
        if (b.closeButton == CloseButton.DELAYED) IntSlider(R.string.ads_beh_close_reveal, b.closeRevealSeconds, AdLimits.CLOSE_REVEAL, { v -> upd { it.copy(closeRevealSeconds = v) } }, "s")
        if (d.spec.kind == AdKind.POPUP) {
            if (d.spec.placement != AdPlacement.FULLSCREEN) SwitchLine(R.string.ads_beh_backdrop, b.closeOnBackdrop) { v -> upd { it.copy(closeOnBackdrop = v) } }
            SwitchLine(R.string.ads_beh_escape, b.closeOnEscape) { v -> upd { it.copy(closeOnEscape = v) } }
        }
        if (d.spec.kind != AdKind.TICKER) SwitchLine(R.string.ads_beh_clickable, b.clickableBody) { v -> upd { it.copy(clickableBody = v) } }

        StyleSectionTitle(R.string.ads_beh_animation)
        Text(stringResource(R.string.ads_beh_enter), style = MaterialTheme.typography.bodySmall)
        ChipLine { AdAnim.values().forEach { a -> FilterChip(selected = b.enter == a, onClick = { upd { it.copy(enter = a) } }, label = { Text(stringResource(animRes(a))) }) } }
        Text(stringResource(R.string.ads_beh_exit), style = MaterialTheme.typography.bodySmall)
        ChipLine { AdAnim.values().forEach { a -> FilterChip(selected = b.exit == a, onClick = { upd { it.copy(exit = a) } }, label = { Text(stringResource(animRes(a))) }) } }
        IntSlider(R.string.ads_beh_anim_ms, b.animationMs, AdLimits.ANIM_MS, { v -> upd { it.copy(animationMs = v) } }, "ms")

        if (d.spec.kind == AdKind.TICKER) {
            val m = b.marquee
            fun updM(f: (AdMarquee) -> AdMarquee) = upd { it.copy(marquee = f(it.marquee)) }
            StyleSectionTitle(R.string.ads_beh_ticker)
            SwitchLine(R.string.ads_beh_ticker_animated, m.animated) { v -> updM { it.copy(animated = v) } }
            if (m.animated) {
                ChipLine { TickerDirection.values().forEach { v -> FilterChip(selected = m.direction == v, onClick = { updM { it.copy(direction = v) } }, label = { Text(stringResource(dirRes(v))) }) } }
                ChipLine { TickerSpeed.values().forEach { v -> FilterChip(selected = m.speed == v, onClick = { updM { it.copy(speed = v) } }, label = { Text(stringResource(speedRes(v))) }) } }
                IntSlider(R.string.ads_beh_ticker_loops, m.loops, AdLimits.TICKER_LOOPS, { v -> updM { it.copy(loops = v) } })
                SwitchLine(R.string.ads_beh_ticker_pause, m.pauseButton) { v -> updM { it.copy(pauseButton = v) } }
            }
        }
    }
}

// ───────────────────────── قواعد العرض ─────────────────────────

private val INTERVAL_PRESETS = listOf(30, 60, 360, 1440, 10080)
private const val DAY_MS = 86_400_000L

@Composable
private fun RulesTab(d: AdDraft, set: (AdDraft) -> Unit) {
    val r = d.spec.rules
    fun upd(f: (AdDisplayRules) -> AdDisplayRules) = set(d.rules(f))
    fun updS(f: (AdSchedule) -> AdSchedule) = upd { it.copy(schedule = f(it.schedule)) }
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        StyleSectionTitle(R.string.ads_rules_frequency)
        ChipLine { AdFrequency.values().forEach { f -> FilterChip(selected = r.frequency == f, onClick = { upd { it.copy(frequency = f) } }, label = { Text(stringResource(freqRes(f))) }) } }
        if (r.frequency == AdFrequency.INTERVAL) {
            ChipLine { INTERVAL_PRESETS.forEach { m -> FilterChip(selected = r.intervalMinutes == m, onClick = { upd { it.copy(intervalMinutes = m) } }, label = { Text(intervalLabel(m)) }) } }
            IntSlider(R.string.ads_rules_interval, r.intervalMinutes, AdLimits.INTERVAL_MIN, { v -> upd { it.copy(intervalMinutes = v) } }, " min")
        }
        IntSlider(R.string.ads_rules_max_views, r.maxTotalViews, AdLimits.MAX_TOTAL_VIEWS, { v -> upd { it.copy(maxTotalViews = v) } })
        Text(stringResource(R.string.ads_rules_max_views_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        StyleSectionTitle(R.string.ads_rules_reappear)
        ChipLine { ReappearTrigger.values().forEach { t -> FilterChip(selected = r.reappear.trigger == t, onClick = { upd { it.copy(reappear = it.reappear.copy(trigger = t)) } }, label = { Text(stringResource(triggerRes(t))) }) } }
        if (r.reappear.trigger != ReappearTrigger.NONE) {
            IntSlider(R.string.ads_rules_reappear_after, r.reappear.afterSeconds, AdLimits.REAPPEAR_SECONDS, { v -> upd { it.copy(reappear = it.reappear.copy(afterSeconds = v)) } }, "s")
            IntSlider(R.string.ads_rules_reappear_times, r.reappear.maxTimes, AdLimits.REAPPEAR_TIMES, { v -> upd { it.copy(reappear = it.reappear.copy(maxTimes = v)) } })
        }

        StyleSectionTitle(R.string.ads_rules_schedule)
        Text(stringResource(R.string.ads_rules_period), style = MaterialTheme.typography.bodySmall)
        ChipLine {
            listOf(1, 7, 30).forEach { days ->
                FilterChip(selected = false, onClick = {
                    val now = System.currentTimeMillis()
                    updS { it.copy(startAtMs = now, endAtMs = now + days * DAY_MS) }
                }, label = { Text(stringResource(R.string.ads_rules_period_days, days)) })
            }
            FilterChip(selected = d.spec.rules.schedule.startAtMs == null && r.schedule.endAtMs == null, onClick = { updS { it.copy(startAtMs = null, endAtMs = null) } }, label = { Text(stringResource(R.string.ads_rules_no_period)) })
        }
        Text(stringResource(R.string.ads_rules_days), style = MaterialTheme.typography.bodySmall)
        ChipLine {
            // ترتيب الأيام كما في JS getDay: 0 = الأحد
            (0..6).forEach { day ->
                val on = ((r.schedule.daysMask shr day) and 1) == 1
                FilterChip(selected = on, onClick = { updS { it.copy(daysMask = it.daysMask xor (1 shl day)) } }, label = { Text(stringResource(dayRes(day))) })
            }
        }
        IntSlider(R.string.ads_rules_from_hour, r.schedule.fromMinute / 60, 0..23, { h -> updS { it.copy(fromMinute = h * 60) } }, ":00")
        IntSlider(R.string.ads_rules_to_hour, r.schedule.toMinute / 60, 1..24, { h -> updS { it.copy(toMinute = h * 60) } }, ":00")
        Text(stringResource(R.string.ads_rules_clock_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        StyleSectionTitle(R.string.ads_rules_audience)
        ChipLine { AdAudience.values().forEach { a -> FilterChip(selected = r.audience == a, onClick = { upd { it.copy(audience = a) } }, label = { Text(stringResource(audienceRes(a))) }) } }
        IntSlider(R.string.ads_rules_priority, r.priority, AdLimits.PRIORITY, { v -> upd { it.copy(priority = v) } })
        Text(stringResource(R.string.ads_rules_priority_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        StyleSectionTitle(R.string.ads_rules_reset)
        Text(stringResource(R.string.ads_rules_reset_hint, r.resetToken), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = {
            upd { it.copy(resetToken = if (it.resetToken >= AdLimits.RESET_TOKEN.last) AdLimits.RESET_TOKEN.first else it.resetToken + 1) }
        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ads_rules_reset_btn)) }
    }
}

@StringRes private fun dayRes(day: Int): Int = when (day) {
    0 -> R.string.ads_day_0; 1 -> R.string.ads_day_1; 2 -> R.string.ads_day_2; 3 -> R.string.ads_day_3
    4 -> R.string.ads_day_4; 5 -> R.string.ads_day_5; else -> R.string.ads_day_6
}

@Composable
private fun intervalLabel(minutes: Int): String = when (minutes) {
    30 -> stringResource(R.string.ads_int_30m); 60 -> stringResource(R.string.ads_int_1h)
    360 -> stringResource(R.string.ads_int_6h); 1440 -> stringResource(R.string.ads_hide_1d)
    10080 -> stringResource(R.string.ads_hide_1w); else -> minutes.toString() + " min"
}
