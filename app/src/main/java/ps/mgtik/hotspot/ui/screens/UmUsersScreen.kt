package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.domain.umengine.AggregateState
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.UmUsersFilter
import ps.mgtik.hotspot.ui.viewmodel.UmSubscriptionFilter
import ps.mgtik.hotspot.ui.viewmodel.UmUsersViewModel
import ps.mgtik.hotspot.ui.designsystem.MgtikAlertDialog
import ps.mgtik.hotspot.ui.designsystem.MgtikButton
import ps.mgtik.hotspot.ui.designsystem.MgtikButtonStyle
import ps.mgtik.hotspot.ui.designsystem.MgtikCheckbox
import ps.mgtik.hotspot.ui.designsystem.MgtikCard
import ps.mgtik.hotspot.ui.designsystem.MgtikFilterChip
import ps.mgtik.hotspot.ui.designsystem.MgtikIconButton
import ps.mgtik.hotspot.ui.designsystem.MgtikExtendedActionButton
import ps.mgtik.hotspot.ui.designsystem.MgtikLinearProgress
import ps.mgtik.hotspot.ui.designsystem.MgtikSearchField
import ps.mgtik.hotspot.ui.designsystem.MgtikTextField
import ps.mgtik.hotspot.ui.designsystem.MgtikDropdownMenu
import ps.mgtik.hotspot.ui.designsystem.MgtikDropdownMenuItem
import ps.mgtik.hotspot.ui.designsystem.MgtikStatusBadge
import ps.mgtik.hotspot.ui.designsystem.MgtikStatus
import ps.mgtik.hotspot.ui.designsystem.MgtikStatTile
import ps.mgtik.hotspot.ui.theme.Dimens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UmUsersScreen(
    onBack: () -> Unit,
    onOpenCleanup: () -> Unit,
    viewModel: UmUsersViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var comment by rememberSaveable { mutableStateOf("") }
    var profile by rememberSaveable { mutableStateOf("") }
    var profileMenu by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<UmUser?>(null) }
    var editPassword by rememberSaveable { mutableStateOf("") }
    var editComment by rememberSaveable { mutableStateOf("") }
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.um_users_title)) },
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    MgtikIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back), onBack)
                },
                actions = {
                    MgtikIconButton(Icons.Default.Refresh, stringResource(R.string.net_refresh), viewModel::refresh, enabled = !state.loading)
                    MgtikIconButton(Icons.Default.DeleteSweep, stringResource(R.string.drawer_item_um_cleanup), onOpenCleanup)
                }
            )
        },
        floatingActionButton = {
            MgtikExtendedActionButton(
                text = stringResource(R.string.um_users_add),
                onClick = { showCreate = true },
                icon = Icons.Default.Add
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = Dimens.ScreenHorizontalPadding, vertical = Dimens.SpaceSM),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSM)
        ) {
            Text(stringResource(R.string.um_users_local_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val enabledCount = state.visibleUsers.count { !it.disabled }
            val disabledCount = state.visibleUsers.count { it.disabled }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    Triple(stringResource(R.string.um_users_all), state.visibleUsers.size, MaterialTheme.colorScheme.primary),
                    Triple(stringResource(R.string.um_users_enabled), enabledCount, ps.mgtik.hotspot.ui.theme.MgtikTheme.extendedColors.success),
                    Triple(stringResource(R.string.um_users_disabled), disabledCount, MaterialTheme.colorScheme.error)
                ).forEach { (label, count, tint) ->
                    MgtikStatTile(selected = false, onClick = null, modifier = Modifier.weight(1f)) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(count.toString(), style = MaterialTheme.typography.titleLarge, color = tint, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            MgtikSearchField(
                query = state.query,
                onQueryChange = viewModel::setQuery,
                placeholder = stringResource(R.string.common_search)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MgtikFilterChip(selected = state.filter == UmUsersFilter.ALL, onClick = { viewModel.setFilter(UmUsersFilter.ALL) }, label = stringResource(R.string.um_users_all))
                MgtikFilterChip(selected = state.filter == UmUsersFilter.ENABLED, onClick = { viewModel.setFilter(UmUsersFilter.ENABLED) }, label = stringResource(R.string.um_users_enabled))
                MgtikFilterChip(selected = state.filter == UmUsersFilter.DISABLED, onClick = { viewModel.setFilter(UmUsersFilter.DISABLED) }, label = stringResource(R.string.um_users_disabled))
            }
            if (state.profiles.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MgtikFilterChip(
                        selected = state.profileFilter == null,
                        onClick = { viewModel.setProfileFilter(null) },
                        label = stringResource(R.string.um_users_profile_all)
                    )
                    state.profiles.forEach { p ->
                        MgtikFilterChip(
                            selected = state.profileFilter.equals(p.name, ignoreCase = true),
                            onClick = { viewModel.setProfileFilter(p.name) },
                            label = p.name
                        )
                    }
                }
            }
            if (state.subscriptionStatesAvailable) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MgtikFilterChip(
                        selected = state.subscriptionFilter == UmSubscriptionFilter.ALL,
                        onClick = { viewModel.setSubscriptionFilter(UmSubscriptionFilter.ALL) },
                        label = stringResource(R.string.um_users_all)
                    )
                    listOf(
                        UmSubscriptionFilter.ACTIVE to R.string.um_users_state_active,
                        UmSubscriptionFilter.WAITING to R.string.um_users_state_waiting,
                        UmSubscriptionFilter.USED to R.string.um_users_state_used,
                        UmSubscriptionFilter.EXPIRED to R.string.um_users_state_expired,
                        UmSubscriptionFilter.NO_PROFILE to R.string.um_users_state_no_profile,
                        UmSubscriptionFilter.NEEDS_REVIEW to R.string.um_users_state_review
                    ).forEach { (filter, label) ->
                        MgtikFilterChip(
                            selected = state.subscriptionFilter == filter,
                            onClick = { viewModel.setSubscriptionFilter(filter) },
                            label = stringResource(label)
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.um_users_count, state.visibleUsers.size, state.totalCount), style = MaterialTheme.typography.labelLarge)
                state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MgtikButton(stringResource(R.string.um_users_select_visible), viewModel::selectVisibleUsers, style = MgtikButtonStyle.Text, enabled = state.visibleUsers.isNotEmpty() && !state.saving)
                MgtikButton(stringResource(R.string.um_users_clear_selection), viewModel::clearSelection, style = MgtikButtonStyle.Text, enabled = state.selectedUsernames.isNotEmpty() && !state.saving)
                Text(stringResource(R.string.um_users_selected_count, state.selectedUsernames.size), style = MaterialTheme.typography.labelMedium, modifier = Modifier.align(Alignment.CenterVertically))
            }
            if (state.selectedUsernames.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MgtikButton(stringResource(R.string.um_users_enable_selected), { viewModel.setSelectedDisabled(false) }, enabled = !state.saving)
                    MgtikButton(stringResource(R.string.um_users_disable_selected), { viewModel.setSelectedDisabled(true) }, style = MgtikButtonStyle.Secondary, enabled = !state.saving)
                }
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (state.loading) MgtikLinearProgress(Modifier.fillMaxWidth())
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.visibleUsers, key = { it.id.ifBlank { it.name } }) { user ->
                    MgtikCard {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            MgtikCheckbox(
                                checked = user.name.lowercase() in state.selectedUsernames,
                                onCheckedChange = { viewModel.setUserSelected(user.name, it) },
                                enabled = !state.saving
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(user.name, style = MaterialTheme.typography.titleMedium)
                                Text(user.packageName ?: stringResource(R.string.um_users_no_profile), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                user.comment?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                                MgtikStatusBadge(
                                    status = if (user.disabled) MgtikStatus.DISABLED else MgtikStatus.ACTIVE,
                                    label = stringResource(if (user.disabled) R.string.um_users_disabled else R.string.um_users_enabled)
                                )
                                if (state.subscriptionStatesAvailable) {
                                    val assignment = state.assignmentStates[user.name.lowercase()]
                                    if (assignment != null) {
                                        val (status, label) = when (assignment) {
                                            AggregateState.ACTIVE -> MgtikStatus.ACTIVE to R.string.um_users_state_active
                                            AggregateState.WAITING -> MgtikStatus.PENDING to R.string.um_users_state_waiting
                                            AggregateState.READY -> MgtikStatus.SUSPENDED to R.string.um_users_state_used
                                            AggregateState.EXPIRED -> MgtikStatus.EXPIRED to R.string.um_users_state_expired
                                            AggregateState.NO_PROFILE -> MgtikStatus.UNKNOWN to R.string.um_users_state_no_profile
                                            AggregateState.NEEDS_REVIEW -> MgtikStatus.PENDING to R.string.um_users_state_review
                                        }
                                        MgtikStatusBadge(status, stringResource(label))
                                    }
                                }
                            }
                            MgtikIconButton(Icons.Default.Edit, stringResource(R.string.owner_btn_edit), onClick = {
                                editTarget = user
                                editPassword = ""
                                editComment = user.comment.orEmpty()
                            }, enabled = !state.saving)
                            MgtikButton(stringResource(if (user.disabled) R.string.um_users_enable else R.string.um_users_disable), { viewModel.setDisabled(user, !user.disabled) }, style = MgtikButtonStyle.Text, enabled = !state.saving)
                        }
                    }
                }
                if (state.nextPage != null) {
                    item(key = "um-users-load-more") {
                        MgtikButton(
                            text = stringResource(R.string.archive_users_load_more),
                            onClick = viewModel::loadNextPage,
                            enabled = !state.loading,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    editTarget?.let { target ->
        MgtikAlertDialog(
            onDismissRequest = { if (!state.saving) editTarget = null },
            title = { Text(stringResource(R.string.um_users_edit_title, target.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.um_users_local_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    MgtikTextField(
                        value = editPassword,
                        onValueChange = { editPassword = it },
                        label = stringResource(R.string.um_users_password),
                        hint = stringResource(R.string.um_users_password_unchanged_hint),
                        visualTransformation = PasswordVisualTransformation()
                    )
                    MgtikTextField(
                        value = editComment,
                        onValueChange = { editComment = it },
                        label = stringResource(R.string.um_generate_comment)
                    )
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                MgtikButton(stringResource(R.string.action_save), {
                    viewModel.updateDetails(target, editPassword, editComment)
                    editTarget = null
                }, enabled = !state.saving, loading = state.saving)
            },
            dismissButton = {
                MgtikButton(stringResource(R.string.common_cancel), { editTarget = null }, style = MgtikButtonStyle.Text, enabled = !state.saving)
            }
        )
    }

    if (showCreate) {
        MgtikAlertDialog(
            onDismissRequest = { if (!state.saving) showCreate = false },
            title = { Text(stringResource(R.string.um_users_add)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MgtikTextField(username, { username = it }, label = stringResource(R.string.um_users_username))
                    MgtikTextField(password, { password = it }, label = stringResource(R.string.um_users_password), visualTransformation = PasswordVisualTransformation())
                    Column {
                        MgtikButton(profile.ifBlank { stringResource(R.string.um_generate_profile) }, { profileMenu = true }, style = MgtikButtonStyle.Secondary)
                        MgtikDropdownMenu(expanded = profileMenu, onDismissRequest = { profileMenu = false }) {
                            state.profiles.forEach { p ->
                                MgtikDropdownMenuItem(
                                    text = { Text(p.name) },
                                    onClick = { profile = p.name; profileMenu = false }
                                )
                            }
                        }
                    }
                    MgtikTextField(comment, { comment = it }, label = stringResource(R.string.um_generate_comment))
                    state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                MgtikButton(stringResource(R.string.um_users_create_on_router), {
                    viewModel.create(username, password, profile, comment)
                }, enabled = !state.saving, loading = state.saving)
            },
            dismissButton = { MgtikButton(stringResource(R.string.common_cancel), { showCreate = false }, style = MgtikButtonStyle.Text, enabled = !state.saving) }
        )
    }
}
