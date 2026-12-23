package org.reolinklocal.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private const val NEW_LOGIN = "new"

/** The saved logins: add, change, delete. A saved password is never on the screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginsScreen(logins: LoginStore, onBack: () -> Unit) {
    var editedId by remember { mutableStateOf<String?>(null) }
    editedId?.let { id ->
        val toList = { editedId = null }
        BackHandler(onBack = toList)
        key(id) {
            LoginForm(
                logins.logins.firstOrNull { it.id == id },
                onSave = { name, user, password ->
                    logins.save(id.takeIf { it != NEW_LOGIN }, name, user, password)
                    toList()
                },
                onDelete = {
                    logins.delete(id)
                    toList()
                },
                onBack = toList,
            )
        }
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.manage_logins)) },
                navigationIcon = { TextButton(onBack) { Text(stringResource(R.string.back)) } },
                actions = { TextButton({ editedId = NEW_LOGIN }) { Text(stringResource(R.string.add_login)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(if (logins.logins.isEmpty()) R.string.no_logins else R.string.logins_help))
            for (login in logins.logins) {
                Card(Modifier.fillMaxWidth().clickable { editedId = login.id }) {
                    Column(Modifier.padding(12.dp)) { LoginLabel(login) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LoginForm(
    login: SavedLogin?,
    onSave: (name: String, user: String, password: String?) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    var name by remember { mutableStateOf(login?.name.orEmpty()) }
    var user by remember { mutableStateOf(login?.user.orEmpty()) }
    // Always empty at the start: the saved password stays in the store.
    val password = remember { TextFieldState() }
    var asksDelete by remember { mutableStateOf(false) }
    val save = {
        val typed = password.text.toString()
        onSave(name.trim().ifEmpty { user }, user, if (login != null && typed.isEmpty()) null else typed)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (login == null) R.string.add_login else R.string.edit_login)) },
                navigationIcon = { TextButton(onBack) { Text(stringResource(R.string.back)) } },
                actions = { TextButton(save, enabled = user.isNotEmpty()) { Text(stringResource(R.string.save)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                name,
                { name = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.login_name)) },
                singleLine = true,
            )
            OutlinedTextField(
                user,
                { user = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.user)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            )
            OutlinedSecureTextField(
                password,
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(if (login == null) R.string.password else R.string.new_password)) },
            )
            if (login != null) TextButton({ asksDelete = true }) { Text(stringResource(R.string.delete)) }
        }
    }
    if (asksDelete) {
        AlertDialog(
            onDismissRequest = { asksDelete = false },
            text = { Text(stringResource(R.string.delete_login_question)) },
            confirmButton = { TextButton(onDelete) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ asksDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
