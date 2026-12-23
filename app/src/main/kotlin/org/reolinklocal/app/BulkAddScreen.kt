package org.reolinklocal.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.reolinklocal.bc.BcClient
import org.reolinklocal.bc.BcCredentials

/** One row of the list: an address that the user can select. */
private class Candidate(val target: Target, isSelected: Boolean) {
    var isSelected by mutableStateOf(isSelected)
    var isBusy by mutableStateOf(false)
    var result by mutableStateOf<AddResult?>(null)
}

private sealed interface SearchState {
    data object Idle : SearchState

    class Running(val done: Int, val total: Int) : SearchState

    class Done(val found: Int) : SearchState

    data object NoNetwork : SearchState
}

/** Adds several cameras with one user and password. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BulkAddScreen(store: CameraStore, logins: LoginStore, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val candidates = remember { mutableStateListOf<Candidate>() }
    val adder = remember {
        BulkAdder { target, user, password ->
            withContext(Dispatchers.IO) { BcClient.connect(target.host, BcCredentials(user, password), target.port).close() }
        }
    }
    var typed by rememberSaveable { mutableStateOf("") }
    var invalid by remember { mutableStateOf(emptyList<String>()) }
    var search by remember { mutableStateOf<SearchState>(SearchState.Idle) }
    var usesSaved by rememberSaveable { mutableStateOf(logins.logins.isNotEmpty()) }
    var loginId by rememberSaveable { mutableStateOf(logins.logins.singleOrNull()?.id) }
    var user by rememberSaveable { mutableStateOf("") }
    // Not saveable: the system would write the secret to its own storage.
    val password = remember { TextFieldState() }
    var isAdding by remember { mutableStateOf(false) }
    var showsLogins by remember { mutableStateOf(false) }

    fun isKnown(target: Target) = store.cameras.any { it.host.equals(target.host, ignoreCase = true) && it.port == target.port }
    fun isOpen(candidate: Candidate) =
        candidate.result?.outcome != AddResult.Outcome.ADDED && !isKnown(candidate.target)
    fun offer(target: Target, isSelected: Boolean) {
        if (candidates.none { it.target == target }) candidates += Candidate(target, isSelected)
    }
    val chosen = candidates.filter { it.isSelected && isOpen(it) }
    val saved = logins.logins.firstOrNull { it.id == loginId }
    val hasLogin = if (usesSaved) saved != null else user.isNotEmpty()

    val add: () -> Unit = {
        val loginUser = if (usesSaved) saved?.user.orEmpty() else user
        val loginPassword = if (usesSaved) saved?.password.orEmpty() else password.text.toString()
        val rows = chosen.associateBy { it.target }
        scope.launch {
            isAdding = true
            rows.values.forEach {
                it.isBusy = true
                it.result = null
            }
            try {
                adder.add(rows.keys.toList(), loginUser, loginPassword) { target, result ->
                    val row = rows.getValue(target)
                    if (result.outcome == AddResult.Outcome.ADDED) {
                        store.save(Camera(newCameraId(), target.label, target.host, target.port, loginUser, loginPassword))
                    }
                    row.result = result
                    row.isBusy = false
                }
            } finally {
                rows.values.forEach { it.isBusy = false }
                isAdding = false
            }
        }
    }
    val startSearch: () -> Unit = {
        scope.launch {
            search = SearchState.Running(0, 0)
            val found = LanSearch(context).search(BcClient.DEFAULT_PORT) { done, total ->
                search = SearchState.Running(done, total)
            }
            // The user selects the found addresses, because a login to a foreign device counts as a failure there.
            found?.forEach { offer(Target(it), isSelected = false) }
            search = if (found == null) SearchState.NoNetwork else SearchState.Done(found.size)
        }
    }

    if (showsLogins) {
        BackHandler { showsLogins = false }
        LoginsScreen(logins, onBack = { showsLogins = false })
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.bulk_title)) },
                navigationIcon = { TextButton(onBack) { Text(stringResource(R.string.back)) } },
                actions = {
                    TextButton(add, enabled = chosen.isNotEmpty() && hasLogin && !isAdding) {
                        Text(stringResource(R.string.bulk_add_count, chosen.size))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).imePadding().fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Text(stringResource(R.string.bulk_note), style = MaterialTheme.typography.bodySmall) }
            item {
                OutlinedButton(startSearch, enabled = search !is SearchState.Running && !isAdding) {
                    Text(stringResource(R.string.search_lan))
                }
                val text = when (val state = search) {
                    SearchState.Idle -> stringResource(R.string.search_help, BcClient.DEFAULT_PORT)
                    is SearchState.Running -> stringResource(R.string.searching, state.done, state.total)
                    is SearchState.Done ->
                        if (state.found == 0) stringResource(R.string.search_none) else stringResource(R.string.search_found, state.found)
                    SearchState.NoNetwork -> stringResource(R.string.search_no_lan)
                }
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
            item {
                OutlinedTextField(
                    typed,
                    { typed = it },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.addresses)) },
                    supportingText = { Text(stringResource(R.string.addresses_help)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    minLines = 2,
                )
                TextButton(
                    {
                        val list = parseTargets(typed)
                        list.targets.forEach { offer(it, isSelected = true) }
                        invalid = list.invalid
                        typed = list.invalid.joinToString(" ")
                    },
                    enabled = typed.isNotBlank(),
                ) { Text(stringResource(R.string.add_to_list)) }
                if (invalid.isNotEmpty()) {
                    Text(
                        stringResource(R.string.addresses_invalid, invalid.joinToString(" ")),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (candidates.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.bulk_selected, chosen.size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton({ candidates.forEach { it.isSelected = isOpen(it) } }, enabled = !isAdding) {
                            Text(stringResource(R.string.select_all))
                        }
                        TextButton({ candidates.forEach { it.isSelected = false } }, enabled = !isAdding) {
                            Text(stringResource(R.string.select_none))
                        }
                    }
                }
            }
            items(candidates, key = { it.target.label }) { row ->
                CandidateRow(row, isOpen(row), isKnown(row.target), isEnabled = !isAdding)
            }
            item {
                Text(stringResource(R.string.bulk_login), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!usesSaved, { usesSaved = false }, { Text(stringResource(R.string.login_typed)) })
                    FilterChip(usesSaved, { usesSaved = true }, { Text(stringResource(R.string.login_saved)) })
                }
            }
            if (usesSaved) {
                if (logins.logins.isEmpty()) item { Text(stringResource(R.string.no_logins)) }
                items(logins.logins, key = { "login " + it.id }) { login ->
                    Row(
                        Modifier.fillMaxWidth().selectable(login.id == loginId, role = Role.RadioButton) { loginId = login.id },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(login.id == loginId, onClick = null, Modifier.padding(12.dp))
                        LoginLabel(login)
                    }
                }
                item { TextButton({ showsLogins = true }) { Text(stringResource(R.string.manage_logins)) } }
            } else {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            user,
                            { user = it },
                            Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.user)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                        )
                        OutlinedSecureTextField(password, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.password)) })
                    }
                }
            }
            item { Text("", Modifier.padding(8.dp)) }
        }
    }
}

@Composable
fun LoginLabel(login: SavedLogin) {
    Column {
        Text(login.name)
        Text(stringResource(R.string.login_user, login.user), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CandidateRow(row: Candidate, isOpen: Boolean, isKnown: Boolean, isEnabled: Boolean) {
    val result = row.result
    val status = when {
        row.isBusy -> stringResource(R.string.connecting)
        result == null -> if (isKnown) stringResource(R.string.already_added) else null
        else -> when (result.outcome) {
            AddResult.Outcome.ADDED -> stringResource(R.string.result_added)
            AddResult.Outcome.WRONG_PASSWORD -> result.remainingAttempts?.let { stringResource(R.string.result_wrong_left, it) }
                ?: stringResource(R.string.result_wrong)
            AddResult.Outcome.TOO_MANY_USERS -> stringResource(R.string.result_too_many)
            AddResult.Outcome.REFUSED -> stringResource(R.string.result_refused, result.code ?: 0)
            AddResult.Outcome.NOT_REACHABLE -> stringResource(R.string.result_unreachable)
            AddResult.Outcome.NOT_SENT_AGAIN -> stringResource(R.string.result_not_sent)
        }
    }
    val isFailure = !row.isBusy && result != null && result.outcome != AddResult.Outcome.ADDED
    Row(
        Modifier.fillMaxWidth().toggleable(row.isSelected && isOpen, enabled = isOpen && isEnabled, role = Role.Checkbox) {
            row.isSelected = it
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(row.isSelected && isOpen, onCheckedChange = null, Modifier.padding(12.dp), enabled = isOpen && isEnabled)
        Column {
            Text(row.target.label)
            if (status != null) {
                Text(
                    status,
                    color = if (isFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
