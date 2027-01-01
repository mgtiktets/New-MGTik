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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.UmUsersFilter
import ps.mgtik.hotspot.ui.viewmodel.UmSubscriptionFilter
import ps.mgtik.hotspot.ui.viewmodel.UmUsersViewModel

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

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.um_users_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.net_refresh))
                    }
                    IconButton(onClick = onOpenCleanup) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = stringResource(R.string.drawer_item_um_cleanup))
                    }
                }
            )
        },
        floatingActionButton = {
            androidx.compose.material3.ExtendedFloatingActionButton(
                onClick = { showCreate = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.um_users_add)) }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(stringResource(R.string.um_users_local_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.common_search)) }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = state.filter == UmUsersFilter.ALL, onClick = { viewModel.setFilter(UmUsersFilter.ALL) }, label = { Text(stringResource(R.string.um_users_all)) })
                FilterChip(selected = state.filter == UmUsersFilter.ENABLED, onClick = { viewModel.setFilter(UmUsersFilter.ENABLED) }, label = { Text(stringResource(R.string.um_users_enabled)) })
                FilterChip(selected = state.filter == UmUsersFilter.DISABLED, onClick = { viewModel.setFilter(UmUsersFilter.DISABLED) }, label = { Text(stringResource(R.string.um_users_disabled)) })
            }
            if (state.profiles.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.profileFilter == null,
                        onClick = { viewModel.setProfileFilter(null) },
                        label = { Text(stringResource(R.string.um_users_profile_all)) }
                    )
                    state.profiles.forEach { p ->
                        FilterChip(
                            selected = state.profileFilter.equals(p.name, ignoreCase = true),
                            onClick = { viewModel.setProfileFilter(p.name) },
                            label = { Text(p.name) }
                        )
                    }
                }
            }
            if (state.subscriptionStatesAvailable) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.subscriptionFilter == UmSubscriptionFilter.ALL,
                        onClick = { viewModel.setSubscriptionFilter(UmSubscriptionFilter.ALL) },
                        label = { Text(stringResource(R.string.um_users_all)) }
                    )
                    listOf(
                        UmSubscriptionFilter.ACTIVE to R.string.um_users_state_active,
                        UmSubscriptionFilter.WAITING to R.string.um_users_state_waiting,
                        UmSubscriptionFilter.USED to R.string.um_users_state_used,
                        UmSubscriptionFilter.EXPIRED to R.string.um_users_state_expired,
                        UmSubscriptionFilter.NO_PROFILE to R.string.um_users_state_no_profile,
                        UmSubscriptionFilter.NEEDS_REVIEW to R.string.um_users_state_review
                    ).forEach { (filter, label) ->
                        FilterChip(
                            selected = state.subscriptionFilter == filter,
                            onClick = { viewModel.setSubscriptionFilter(filter) },
                            label = { Text(stringResource(label)) }
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${state.visibleUsers.size} / ${state.totalCount}", style = MaterialTheme.typography.labelLarge)
                state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = viewModel::selectVisibleUsers, enabled = state.visibleUsers.isNotEmpty() && !state.saving) {
                    Text(stringResource(R.string.um_users_select_visible))
                }
                TextButton(onClick = viewModel::clearSelection, enabled = state.selectedUsernames.isNotEmpty() && !state.saving) {
                    Text(stringResource(R.string.um_users_clear_selection))
                }
                Text(stringResource(R.string.um_users_selected_count, state.selectedUsernames.size), style = MaterialTheme.typography.labelMedium, modifier = Modifier.align(Alignment.CenterVertically))
            }
            if (state.selectedUsernames.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.setSelectedDisabled(false) }, enabled = !state.saving) {
                        Text(stringResource(R.string.um_users_enable_selected))
                    }
                    Button(onClick = { viewModel.setSelectedDisabled(true) }, enabled = !state.saving) {
                        Text(stringResource(R.string.um_users_disable_selected))
                    }
                }
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (state.loading) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.visibleUsers, key = { it.id.ifBlank { it.name } }) { user ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Checkbox(
                                checked = user.name.lowercase() in state.selectedUsernames,
                                onCheckedChange = { viewModel.setUserSelected(user.name, it) },
                                enabled = !state.saving
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(user.name, style = MaterialTheme.typography.titleMedium)
                                Text(user.packageName ?: stringResource(R.string.um_users_no_profile), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                user.comment?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                                Text(
                                    stringResource(if (user.disabled) R.string.um_users_disabled else R.string.um_users_enabled),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (user.disabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = {
                                    editTarget = user
                                    editPassword = ""
                                    editComment = user.comment.orEmpty()
                                },
                                enabled = !state.saving
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.owner_btn_edit))
                            }
                            TextButton(onClick = { viewModel.setDisabled(user, !user.disabled) }, enabled = !state.saving) {
                                Text(stringResource(if (user.disabled) R.string.um_users_enable else R.string.um_users_disable))
                            }
                        }
                    }
                }
                if (state.nextPage != null) {
                    item(key = "um-users-load-more") {
                        Button(
                            onClick = viewModel::loadNextPage,
                            enabled = !state.loading,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.archive_users_load_more))
                        }
                    }
                }
            }
        }
    }

    editTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!state.saving) editTarget = null },
            title = { Text(stringResource(R.string.um_users_edit_title, target.name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.um_users_local_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = editPassword,
                        onValueChange = { editPassword = it },
                        label = { Text(stringResource(R.string.um_users_password)) },
                        placeholder = { Text(stringResource(R.string.um_users_password_unchanged_hint)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = editComment,
                        onValueChange = { editComment = it },
                        label = { Text(stringResource(R.string.um_generate_comment)) },
                        singleLine = true
                    )
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateDetails(target, editPassword, editComment)
                        editTarget = null
                    },
                    enabled = !state.saving
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editTarget = null }, enabled = !state.saving) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { if (!state.saving) showCreate = false },
            title = { Text(stringResource(R.string.um_users_add)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(username, { username = it }, label = { Text(stringResource(R.string.um_users_username)) }, singleLine = true)
                    OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.um_users_password)) }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    Column {
                        TextButton(onClick = { profileMenu = true }) {
                            Text(profile.ifBlank { stringResource(R.string.um_generate_profile) })
                        }
                        androidx.compose.material3.DropdownMenu(expanded = profileMenu, onDismissRequest = { profileMenu = false }) {
                            state.profiles.forEach { p ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(p.name) },
                                    onClick = { profile = p.name; profileMenu = false }
                                )
                            }
                        }
                    }
                    OutlinedTextField(comment, { comment = it }, label = { Text(stringResource(R.string.um_generate_comment)) }, singleLine = true)
                    state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.create(username, password, profile, comment)
                }, enabled = !state.saving) { Text(stringResource(R.string.um_users_create_on_router)) }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }, enabled = !state.saving) { Text(stringResource(R.string.common_cancel)) } }
        )
    }
}
