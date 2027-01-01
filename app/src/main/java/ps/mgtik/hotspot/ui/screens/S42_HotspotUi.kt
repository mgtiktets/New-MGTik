package ps.mgtik.hotspot.ui.screens

import android.widget.Toast
import ps.mgtik.hotspot.domain.export.TextWriteResult
import ps.mgtik.hotspot.domain.export.VerifiedTextWriter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.ui.designsystem.ActiveFilter
import ps.mgtik.hotspot.ui.designsystem.ActiveFilterChips
import ps.mgtik.hotspot.ui.designsystem.MgtikAction
import ps.mgtik.hotspot.ui.designsystem.MgtikCollapsibleSection
import ps.mgtik.hotspot.ui.designsystem.MgtikCollapsingHeaderLayout
import ps.mgtik.hotspot.ui.designsystem.MgtikEmptyStateWithAction
import ps.mgtik.hotspot.ui.designsystem.MgtikErrorState
import ps.mgtik.hotspot.ui.designsystem.MgtikMono
import ps.mgtik.hotspot.ui.designsystem.MgtikOfflineBanner
import ps.mgtik.hotspot.ui.designsystem.MgtikSkeletonList
import ps.mgtik.hotspot.ui.designsystem.MgtikStatTile
import ps.mgtik.hotspot.ui.designsystem.rememberCollapsingHeaderState
import ps.mgtik.hotspot.ui.designsystem.rememberIsOnline
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.viewmodel.HotspotSection

/*
 * مكوّنات واجهة Hotspot الموحّدة (S42): نفس لغة S16/S40/S10 (رأس قابل للطيّ، مؤشرات قابلة للنقر، بحث + ورقة فلاتر،
 * شرائح الفلاتر النشطة، سحب للتحديث) مع ورقة تفاصيل واحدة لكل مورد. عرض فقط: كل المنطق (التحميل/الإجراءات) عند المستدعي.
 */

// ───────────────────────── مؤشرات الرأس ─────────────────────────

/** بطاقة مؤشر قابلة للنقر (تُفعّل فلتراً)؛ [onClick] = null ⇒ عرض فقط. القيمة «–» تعني «لم تُقرأ بعد» لا صفراً. */
@Composable
internal fun HotspotKpiTile(label: String, value: String, color: Color, selected: Boolean, onClick: (() -> Unit)?) {
    MgtikStatTile(selected = selected, onClick = onClick, modifier = Modifier.width(104.dp)) {
        Column(Modifier.padding(Dimens.SpaceSM), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)) {
                Box(Modifier.size(8.dp).background(color, CircleShape))
                Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** صف مؤشرات أفقي قابل للتمرير (يبقى مقروءاً على الشاشات الضيقة). */
@Composable
internal fun HotspotKpiStrip(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM),
        content = content
    )
}

/** بحث + زر فلاتر بشارة عدد الفلاتر النشطة (نفس شكل S16/S40). [onOpenFilters] = null يخفي الزر. */
@Composable
internal fun HotspotSearchRow(
    query: String, onQuery: (String) -> Unit, hint: String, activeFilters: Int, onOpenFilters: (() -> Unit)?,
    extraAction: (@Composable () -> Unit)? = null
) {
    val filterDesc = if (activeFilters > 0) stringResource(R.string.ds_filter_open_count_fmt, activeFilters) else stringResource(R.string.ds_filter_open)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
        OutlinedTextField(
            value = query, onValueChange = onQuery, singleLine = true,
            placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_close))
                }
            },
            shape = RoundedCornerShape(Dimens.RadiusMD),
            modifier = Modifier.weight(1f)
        )
        if (onOpenFilters != null) FilledTonalIconButton(onClick = onOpenFilters, modifier = Modifier.semantics { contentDescription = filterDesc }) {
            BadgedBox(badge = { if (activeFilters > 0) Badge { Text(activeFilters.toString()) } }) {
                Icon(Icons.Default.Tune, contentDescription = null)
            }
        }
        extraAction?.invoke()
    }
}

/** تنبيه مضمّن: فشل تحديث مع بقاء آخر بيانات ناجحة ظاهرة (لا تُخفى ولا تُمحى). */
@Composable
private fun HotspotInlineError(text: String, onRetry: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = RoundedCornerShape(Dimens.RadiusSM), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = Dimens.SpaceMD, top = Dimens.SpaceXS, bottom = Dimens.SpaceXS), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Icon(Icons.Default.ErrorOutline, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeMedium))
            Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
        }
    }
}

// ───────────────────────── حاوية القائمة ─────────────────────────

/**
 * هيكل قائمة موحّد لتبويبات Hotspot: رأس يطوي مع التمرير (عدم اتصال ← تنبيه تحديث ← مؤشرات ← بحث/فلاتر ← شرائح نشطة)،
 * سحب للتحديث، وحالات التحميل/الخطأ/الفراغ/«لا نتائج». القراءة والتصفية يقرّرهما المستدعي ([visible] مصفّاة جاهزة).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> HotspotListScaffold(
    section: HotspotSection<T>,
    visible: List<T>,
    itemKey: (T) -> Any,
    emptyIcon: ImageVector,
    emptyTitle: String,
    emptyHint: String?,
    filtered: Boolean,
    onClearAll: () -> Unit,
    onRefresh: () -> Unit,
    onFabExpanded: (Boolean) -> Unit,
    kpis: @Composable RowScope.() -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    searchHint: String,
    filterCount: Int,
    onOpenFilters: (() -> Unit)?,
    chips: List<ActiveFilter>,
    onRemoveChip: (ActiveFilter) -> Unit,
    onClearChips: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    extraAction: (@Composable () -> Unit)? = null,
    row: @Composable (T) -> Unit
) {
    val isOnline by rememberIsOnline()
    val headerState = rememberCollapsingHeaderState()
    val listState = rememberLazyListState()
    val pullState = rememberPullToRefreshState()
    val expanded by remember { derivedStateOf { headerState.collapsedFraction < 0.5f } }
    LaunchedEffect(expanded) { onFabExpanded(expanded) }
    val refreshing = section.loading && section.loaded
    val error = section.errorResId

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            MgtikCollapsingHeaderLayout(
                state = headerState,
                listState = listState,
                modifier = Modifier.fillMaxSize(),
                header = {
                    Column(
                        Modifier.padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
                        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
                    ) {
                        if (!isOnline) MgtikOfflineBanner()
                        if (section.loaded && error != null) HotspotInlineError(stringResource(R.string.hui_refresh_failed), onRefresh)
                        HotspotKpiStrip(kpis)
                        HotspotSearchRow(query, onQuery, searchHint, filterCount, onOpenFilters, extraAction)
                        ActiveFilterChips(filters = chips, onRemove = onRemoveChip, onClearAll = onClearChips)
                    }
                }
            ) { headerHeight ->
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = onRefresh,
                    state = pullState,
                    modifier = Modifier.fillMaxSize(),
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullState,
                            isRefreshing = refreshing,
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = headerHeight)
                        )
                    }
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(Dimens.ItemSpacing),
                        contentPadding = PaddingValues(
                            start = Dimens.ScreenHorizontalPadding, end = Dimens.ScreenHorizontalPadding,
                            top = headerHeight + Dimens.SpaceSM, bottom = 96.dp // لا يغطي الزر العائم آخر عنصر
                        )
                    ) {
                        when {
                            !section.loaded && error != null && !section.loading -> item(key = "error") {
                                MgtikErrorState(
                                    title = stringResource(R.string.live_err_data), message = stringResource(error),
                                    onRetry = onRefresh, modifier = Modifier.fillMaxWidth()
                                )
                            }
                            !section.loaded -> item(key = "loading") { MgtikSkeletonList() }
                            section.items.isEmpty() -> item(key = "empty") {
                                MgtikEmptyStateWithAction(icon = emptyIcon, title = emptyTitle, hint = emptyHint, modifier = Modifier.fillMaxWidth())
                            }
                            visible.isEmpty() -> item(key = "no-match") {
                                MgtikEmptyStateWithAction(
                                    icon = Icons.Default.SearchOff,
                                    title = stringResource(R.string.ds_empty_filtered_title),
                                    hint = stringResource(R.string.ds_empty_filtered_hint),
                                    actionLabel = if (filtered) stringResource(R.string.ds_empty_clear_filters) else null,
                                    onAction = if (filtered) onClearAll else null,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            else -> items(visible, key = itemKey, contentType = { "row" }) { row(it) }
                        }
                    }
                }
            }
        }
        footer?.invoke()
    }
}

// ───────────────────────── ورقة التفاصيل ─────────────────────────

/** صف تفصيل: [mono] للقيم التقنية (IP/MAC/كلمة المرور)، و[trailing] لإجراء صغير بجانب القيمة (كإظهار كلمة المرور). */
internal data class HotspotDetailRow(val label: String, val value: String, val mono: Boolean = false, val trailing: (@Composable () -> Unit)? = null)

/** قسم تفاصيل قابل للطيّ؛ الأقسام الفارغة لا تُرسم. */
internal data class HotspotDetailSection(val title: String, val rows: List<HotspotDetailRow>, val initiallyExpanded: Boolean = true)

/** صف تفصيل اختياري: يُحذف إن كانت القيمة فارغة (حقل غير مضبوط على الراوتر). */
internal fun optRow(label: String, value: String, mono: Boolean = false): HotspotDetailRow? =
    if (value.isBlank()) null else HotspotDetailRow(label, value, mono)

@Composable
private fun HotspotQuickAction(a: MgtikAction, enabled: Boolean, modifier: Modifier = Modifier) {
    val on = a.enabled && enabled
    Column(
        modifier
            .alpha(if (on) 1f else 0.38f)
            .clip(RoundedCornerShape(Dimens.RadiusMD))
            .clickable(enabled = on, role = Role.Button, onClick = a.onClick)
            .padding(vertical = Dimens.SpaceSM),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXS)
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(44.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(a.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(Dimens.IconSizeLarge))
            }
        }
        Text(a.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun HotspotDetailRowView(r: HotspotDetailRow) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
        Text(r.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.42f))
        // الوزن على Box لا على SelectionContainer: الأخير لا يمرّر الوزن للصف فتأخذ القيمة كل العرض وتختفي التسمية
        Box(Modifier.weight(0.58f)) {
            SelectionContainer {
                Text(
                    r.value.ifBlank { "-" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    fontFamily = if (r.mono) MgtikMono else null, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth()
                )
            }
        }
        r.trailing?.invoke()
    }
}

@Composable
private fun DangerZone(actions: List<MgtikAction>, enabled: Boolean) {
    val error = MaterialTheme.colorScheme.error
    Surface(
        shape = RoundedCornerShape(Dimens.RadiusLG), color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f),
        border = BorderStroke(1.dp, error.copy(alpha = 0.35f)), modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(Dimens.SpaceMD), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
            Text(stringResource(R.string.hui_danger_zone), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = error)
            actions.forEach { a ->
                OutlinedButton(
                    onClick = a.onClick, enabled = a.enabled && enabled, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = error),
                    border = BorderStroke(1.dp, error.copy(alpha = 0.5f))
                ) {
                    Icon(a.icon, contentDescription = null, modifier = Modifier.size(Dimens.IconSizeMedium))
                    Spacer(Modifier.width(Dimens.SpaceSM))
                    Text(a.label)
                }
            }
        }
    }
}

/**
 * ورقة تفاصيل المورد: رأس (حرف + اسم + وصف)، فتحة [header] للحالة/الإحصاءات، صف إجراءات سريعة [quick]،
 * أقسام تفاصيل قابلة للطيّ [sections]، ثم منطقة الإجراءات الحسّاسة [danger] منفصلة بصرياً. [busy] يعطّل كل الإجراءات.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HotspotDetailSheet(
    title: String,
    subtitle: String?,
    avatarColor: Color,
    quick: List<MgtikAction>,
    sections: List<HotspotDetailSection>,
    danger: List<MgtikAction>,
    busy: Boolean,
    onDismiss: () -> Unit,
    header: (@Composable () -> Unit)? = null
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.ScreenHorizontalPadding).padding(bottom = Dimens.SpaceLG),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)
        ) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceMD)) {
                Box(Modifier.size(48.dp).background(avatarColor.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                    Text(
                        title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•",
                        color = avatarColor, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXXS)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            header?.invoke()
            quick.chunked(3).forEach { rowActions ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                    rowActions.forEach { a -> HotspotQuickAction(a, enabled = !busy, modifier = Modifier.weight(1f)) }
                    repeat(3 - rowActions.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            sections.filter { it.rows.isNotEmpty() }.forEach { s ->
                MgtikCollapsibleSection(title = s.title, stateKey = "hs_sheet_" + s.title, initiallyExpanded = s.initiallyExpanded) {
                    s.rows.forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        HotspotDetailRowView(r)
                    }
                }
            }
            if (danger.isNotEmpty()) DangerZone(danger, enabled = !busy)
        }
    }
}

/** زر الإجراءات الذكية بجانب البحث (يفتح ورقة بإجراءات تشغيلية جاهزة يحسب المستدعي أعدادها من البيانات المقروءة). */
@Composable
internal fun HotspotSmartButton(onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick) {
        Icon(Icons.Default.AutoAwesome, contentDescription = stringResource(R.string.hui_smart_actions))
    }
}

/** اسم ملف TXT بوقت الحفظ: hotspot_users_20261215_1030.txt */
internal fun hotspotTxtName(prefix: String, ext: String = "txt"): String =
    prefix + "_" + java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.ENGLISH).format(java.util.Date()) + "." + ext

/**
 * حفظ نص في ملف يختار المستخدم مكانه (CreateDocument) بترميز UTF-8؛ يُرجع دالة (اسم الملف، المحتوى).
 * الكتابة محلية فقط ولا تلمس الراوتر. يُتحقق من الملف بعد الكتابة بقراءته من جديد، ويُعرض السبب الحقيقي عند الفشل
 * بدل إعلان النجاح لملف فارغ.
 *
 * مهم: يجب استدعاء هذه الدالة من Composable يبقى في الشاشة طوال العملية (لا داخل ورقة/حوار يُغلق بعد النقر)؛
 * وإلا يُلغى تسجيل الـlauncher قبل وصول النتيجة فيُنشئ النظام ملفاً فارغاً ولا يصل إليه المحتوى.
 */
@Composable
internal fun rememberTextSaver(mime: String = "text/plain"): (String, String) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
        val text = pending
        pending = null
        if (uri != null && text != null) {
            val result = VerifiedTextWriter.write(
                text,
                openOut = { context.contentResolver.openOutputStream(uri, "wt") },
                openIn = { context.contentResolver.openInputStream(uri) }
            )
            val msg = when (result) {
                is TextWriteResult.Ok -> context.getString(R.string.hui_txt_saved)
                TextWriteResult.EmptyContent -> context.getString(R.string.hui_txt_empty)
                TextWriteResult.CannotOpen -> context.getString(R.string.hui_txt_failed)
                is TextWriteResult.Mismatch -> context.getString(R.string.hui_txt_mismatch, result.expected, result.actual)
                is TextWriteResult.Failed -> context.getString(R.string.hui_txt_failed) + ": " + (result.error.message ?: result.error.javaClass.simpleName)
            }
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    return { name, text -> pending = text; launcher.launch(name) }
}
