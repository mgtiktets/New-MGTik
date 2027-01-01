package ps.mgtik.hotspot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.domain.generation.CodeFormat
import ps.mgtik.hotspot.domain.generation.GenerationRules
import ps.mgtik.hotspot.domain.generation.PasswordType
import ps.mgtik.hotspot.ui.components.bars.MgtikTopAppBar
import ps.mgtik.hotspot.ui.viewmodel.UmLocalGenerationViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UmLocalGenerationScreen(
    onBack: () -> Unit,
    onStarted: (String) -> Unit,
    viewModel: UmLocalGenerationViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    var selectedProfile by rememberSaveable { mutableStateOf<String?>(null) }
    var countText by rememberSaveable { mutableStateOf("100") }
    var prefix by rememberSaveable { mutableStateOf("") }
    var lengthText by rememberSaveable { mutableStateOf("8") }
    var format by rememberSaveable { mutableStateOf(CodeFormat.NUMERIC_ONLY.name) }
    var modeName by rememberSaveable { mutableStateOf("RANDOM") }
    var passwordType by rememberSaveable { mutableStateOf(PasswordType.SAME_AS_USERNAME.name) }
    var passwordLengthText by rememberSaveable { mutableStateOf("6") }
    var comment by rememberSaveable { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }

    val profile = state.profiles.firstOrNull { it.linkedProfileName == selectedProfile }
        ?: state.profiles.firstOrNull()
    LaunchedEffect(state.profiles) {
        if (selectedProfile == null || state.profiles.none { it.linkedProfileName == selectedProfile }) {
            selectedProfile = state.profiles.firstOrNull()?.linkedProfileName
        }
    }
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            if (event is ps.mgtik.hotspot.ui.viewmodel.UmLocalGenerationEvent.Started) onStarted(event.executionId)
        }
    }

    val count = countText.toIntOrNull() ?: 0
    val length = lengthText.toIntOrNull() ?: 0
    val passwordLength = passwordLengthText.toIntOrNull() ?: 0
    val password = PasswordType.parse(passwordType) ?: PasswordType.SAME_AS_USERNAME
    val valid = profile != null && count in 1..GenerationRules.MAX_COUNT &&
        length in GenerationRules.MIN_CODE_LENGTH..GenerationRules.MAX_CODE_LENGTH &&
        prefix.length <= GenerationRules.MAX_PREFIX_LENGTH &&
        (password == PasswordType.SAME_AS_USERNAME || passwordLength in GenerationRules.MIN_PASSWORD_LENGTH..GenerationRules.MAX_PASSWORD_LENGTH) &&
        !state.isSubmitting

    Scaffold(
        topBar = {
            MgtikTopAppBar(
                title = { Text(stringResource(R.string.um_generate_title)) },
                navigationIcon = {
                    androidx.compose.material3.IconButton(onClick = onBack) {
                        androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
                actions = {
                    androidx.compose.material3.IconButton(onClick = viewModel::refresh, enabled = !state.loading) {
                        androidx.compose.material3.Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.net_refresh))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(stringResource(R.string.um_generate_local_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(
                    value = profile?.linkedProfileName.orEmpty(),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.um_generate_profile)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true).fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    state.profiles.forEach { item ->
                        DropdownMenuItem(
                            text = { Text(item.displayNameAr.ifBlank { item.linkedProfileName }) },
                            onClick = { selectedProfile = item.linkedProfileName; expanded = false }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = countText, onValueChange = { countText = it.filter(Char::isDigit).take(5) },
                label = { Text(stringResource(R.string.um_generate_count)) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = prefix, onValueChange = { prefix = it.take(GenerationRules.MAX_PREFIX_LENGTH) },
                label = { Text(stringResource(R.string.um_generate_prefix)) },
                supportingText = { Text(stringResource(R.string.um_generate_prefix_hint)) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = lengthText, onValueChange = { lengthText = it.filter(Char::isDigit).take(2) },
                label = { Text(stringResource(R.string.um_generate_code_length)) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )

            Text(stringResource(R.string.um_generate_mode), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = modeName == "RANDOM", onClick = { modeName = "RANDOM" }, label = { Text(stringResource(R.string.um_generate_mode_random)) })
                FilterChip(selected = modeName == "SEQUENTIAL", onClick = {
                    modeName = "SEQUENTIAL"
                    format = CodeFormat.NUMERIC_ONLY.name
                }, label = { Text(stringResource(R.string.um_generate_mode_sequential)) })
            }

            Text(stringResource(R.string.um_generate_format), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(CodeFormat.NUMERIC_ONLY, CodeFormat.ALPHANUMERIC, CodeFormat.UPPERCASE_ONLY).forEach { option ->
                    FilterChip(selected = format == option.name, onClick = { if (modeName != "SEQUENTIAL" || option == CodeFormat.NUMERIC_ONLY) format = option.name }, enabled = modeName != "SEQUENTIAL" || option == CodeFormat.NUMERIC_ONLY, label = {
                        Text(stringResource(when (option) {
                            CodeFormat.NUMERIC_ONLY -> R.string.um_generate_numeric
                            CodeFormat.ALPHANUMERIC -> R.string.um_generate_alphanumeric
                            else -> R.string.um_generate_uppercase
                        }))
                    })
                }
            }

            Text(stringResource(R.string.um_generate_password), style = MaterialTheme.typography.titleSmall)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(PasswordType.SAME_AS_USERNAME, PasswordType.NUMERIC_ONLY, PasswordType.ALPHANUMERIC, PasswordType.MIXED_CASE_ALNUM).forEach { option ->
                    FilterChip(
                        selected = passwordType == option.name,
                        onClick = { passwordType = option.name },
                        label = { Text(stringResource(when (option) {
                            PasswordType.SAME_AS_USERNAME -> R.string.um_generate_password_same
                            PasswordType.NUMERIC_ONLY -> R.string.um_generate_numeric
                            PasswordType.ALPHANUMERIC -> R.string.um_generate_alphanumeric
                            else -> R.string.um_generate_password_mixed
                        })) }
                    )
                }
            }
            if (password != PasswordType.SAME_AS_USERNAME) {
                OutlinedTextField(
                    value = passwordLengthText, onValueChange = { passwordLengthText = it.filter(Char::isDigit).take(2) },
                    label = { Text(stringResource(R.string.um_generate_password_length)) },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
            }
            OutlinedTextField(
                value = comment, onValueChange = { comment = it.take(GenerationRules.MAX_COMMENT_LENGTH) },
                label = { Text(stringResource(R.string.um_generate_comment)) },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )

            state.errorMessageResId?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    val selected = profile ?: return@Button
                    viewModel.start(
                        selected,
                        ps.mgtik.hotspot.ui.viewmodel.UmLocalGenerationInput(
                            count = count,
                            prefix = prefix,
                            format = format,
                            codeLength = length,
                            mode = modeName,
                            passwordType = passwordType,
                            passwordLength = if (password == PasswordType.SAME_AS_USERNAME) 0 else passwordLength,
                            comment = comment
                        )
                    )
                },
                enabled = valid,
                modifier = Modifier.fillMaxWidth().height(54.dp)
            ) { Text(stringResource(R.string.um_generate_start)) }
            Spacer(Modifier.width(1.dp))
        }
    }
}
