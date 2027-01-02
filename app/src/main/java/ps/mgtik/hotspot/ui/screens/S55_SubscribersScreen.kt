package ps.mgtik.hotspot.ui.screens

import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButtonStyle

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.subscription.RouterDirectory
import ps.mgtik.hotspot.data.subscription.DiscoveredRouterAccount
import ps.mgtik.hotspot.domain.model.AccountSource
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.subscription.SubscriberDirectory
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.designsystem.MgtikCard
import ps.mgtik.hotspot.ui.designsystem.MgtikSearchField
import ps.mgtik.hotspot.ui.theme.Dimens
import ps.mgtik.hotspot.ui.util.LocalCurrencySymbol
import java.time.Instant

private enum class SubscriberFilter(@StringRes val title: Int) {
    ALL(R.string.subs_filter_all), ENDING(R.string.subs_filter_ending), DEBT(R.string.subs_filter_debt),
    PENDING(R.string.subs_filter_pending)
}

/** دليل موحد للمشتركين يجمع اشتراكات User Manager وPPPoE وHotspot بحسب رقم الهاتف الموثوق. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S55_SubscribersScreen(
    subscriptions: List<Subscription>,
    phoneKey: (String) -> String?,
    onOpenSubscription: (String) -> Unit,
    onNew: () -> Unit,
    onBack: () -> Unit,
    routerDirectory: RouterDirectory? = null,
    routerReadFailed: Boolean = false,
    onLinkAccount: (DiscoveredRouterAccount) -> Unit = {}
) {
    var filter by rememberSaveable { mutableStateOf(SubscriberFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    val currency = LocalCurrencySymbol.current
    val all = SubscriberDirectory.group(subscriptions, Instant.now(), phoneKey)
    val shown = all.filter { person ->
        val q = query.trim()
        (q.isEmpty() || person.name.contains(q, true) || person.phone.contains(q) ||
            person.subscriptions.any { it.customerUsername.contains(q, true) }) &&
            when (filter) {
                SubscriberFilter.ALL -> true
                SubscriberFilter.ENDING -> person.endingSoon
                SubscriberFilter.DEBT -> person.debtMinor > 0
                SubscriberFilter.PENDING -> person.pending
            }
    }

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.subs_title)) },
                navigationIcon = { MgtikIconButton(icon = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), onClick = onBack) },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onNew, icon = { Icon(Icons.Default.PersonAdd, null) },
                text = { Text(stringResource(R.string.subs_new)) })
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = Dimens.ScreenHorizontalPadding)) {
            MgtikSearchField(query, { query = it }, stringResource(R.string.subs_search))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)) {
                SubscriberFilter.values().forEach { f ->
                    FilterChip(filter == f, onClick = { filter = f }, label = { Text(stringResource(f.title)) })
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM), contentPadding = PaddingValues(bottom = Dimens.Space3XL * 3)) {
                item {
                    Text("حسابات مكتشفة على الراوتر", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    when {
                        routerReadFailed -> Text("تعذرت قراءة حسابات الراوتر. لم يتم اعتبارها حسابات غير موجودة.", color = MaterialTheme.colorScheme.error)
                        routerDirectory == null -> Text("لم تكتمل قراءة حسابات الراوتر بعد.", style = MaterialTheme.typography.bodySmall)
                        routerDirectory.accounts.isEmpty() -> Text("لم تُكتشف حسابات في المصادر المقروءة.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                routerDirectory?.accounts?.distinctBy { it.source to it.name }?.forEach { account ->
                    item(key = "router:${account.source.name}:${account.name}") {
                        val linked = subscriptions.firstOrNull {
                            it.source == account.source && it.customerUsername.equals(account.name, ignoreCase = true)
                        }
                        MgtikCard {
                            Text(account.name, fontWeight = FontWeight.Bold)
                            Text(
                                when (account.source) {
                                    AccountSource.USER_MANAGER -> "User Manager"
                                    AccountSource.PPP -> "PPPoE"
                                    AccountSource.HOTSPOT -> "Hotspot"
                                } + " · " + account.profile +
                                    if (account.disabled) " · معطّل" else " · مفعّل",
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (linked != null) {
                                Text("يوجد اشتراك مطابق للمصدر واسم الحساب: ${linked.id} — يلزم التحقق من الراوتر قبل الربط.", color = MaterialTheme.colorScheme.primary)
                            } else {
                                Text("حساب مكتشف — لم يُثبت أنه يمثل عميلاً", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { onLinkAccount(account) }) { Text("ربط باشتراك") }
                            }
                        }
                    }
                }
                if (shown.isEmpty()) item { Text(stringResource(R.string.subs_empty)) }
                items(shown, key = { it.key }) { person ->
                    MgtikCard {
                        Text(person.name, fontWeight = FontWeight.Bold)
                        if (person.phone.isNotBlank()) Text(person.phone, style = MaterialTheme.typography.bodySmall)
                        if (person.debtMinor > 0) Text(stringResource(R.string.subs_debt, formatMoney(person.debtMinor), currency), color = MaterialTheme.colorScheme.error)
                        person.subscriptions.forEach { s ->
                            HorizontalDivider(Modifier.padding(vertical = Dimens.SpaceXS))
                            Column(Modifier.fillMaxWidth().clickable { onOpenSubscription(s.id) }) {
                                Text("${stringResource(when (s.source) { AccountSource.USER_MANAGER -> R.string.module_um; AccountSource.PPP -> R.string.bb_title; AccountSource.HOTSPOT -> R.string.hotspot_title })} · ${s.customerUsername} · ${s.profileName}")
                                Text(stringResource(subscriptionStatusRes(s.status)) + " · " + s.expiresAt.take(10) +
                                    (if (s.pendingOp != null) " · " + stringResource(R.string.subs_filter_pending) else ""),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}