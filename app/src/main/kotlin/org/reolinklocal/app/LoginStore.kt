package org.reolinklocal.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

/** A user and password that the user can give to several cameras. No screen shows [password]. */
class SavedLogin(val id: String, val name: String, val user: String, val password: String) {
    override fun toString() = "SavedLogin(***)"
}

/** The saved logins, in a [SecretFile]. A camera keeps its own copy of the login that added it. */
class LoginStore(context: Context) {
    private val file = SecretFile(context, "logins")

    var logins: List<SavedLogin> by mutableStateOf(load())
        private set

    /** Adds a login, or changes the one with this [id]. A null [password] keeps the old one. */
    fun save(id: String?, name: String, user: String, password: String?) {
        val old = logins.firstOrNull { it.id == id }
        val login = SavedLogin(old?.id ?: UUID.randomUUID().toString(), name, user, password ?: old?.password.orEmpty())
        write(if (old == null) logins + login else logins.map { if (it.id == login.id) login else it })
    }

    fun delete(id: String) = write(logins.filter { it.id != id })

    private fun write(changed: List<SavedLogin>) {
        val json = JSONArray()
        for (login in changed) {
            json.put(
                JSONObject()
                    .put("id", login.id)
                    .put("name", login.name)
                    .put("user", login.user)
                    .put("password", login.password),
            )
        }
        file.write(json.toString())
        logins = changed
    }

    private fun load(): List<SavedLogin> {
        val text = file.read() ?: return emptyList()
        return try {
            val json = JSONArray(text)
            List(json.length()) { index ->
                val item = json.getJSONObject(index)
                SavedLogin(item.getString("id"), item.getString("name"), item.getString("user"), item.getString("password"))
            }
        } catch (_: JSONException) {
            emptyList()
        }
    }
}
